// SPDX-License-Identifier: GPL-3.0-only
// Secure Keyboard unlock page (Cloudflare Worker).
//
// Stripe sends the buyer here after paying:  /thanks?session_id={CHECKOUT_SESSION_ID}
// The worker asks Stripe whether that checkout was paid, then shows an SK1 unlock key the app
// checks offline. The same checkout always gives the same key, so a reload is safe.
//
// Secrets (set in Cloudflare, never in this file or the repo):
//   STRIPE_KEY       a Stripe restricted key with read access to Checkout Sessions only (rk_live_...)
//   SK_SIGNING_SEED  the private signing key file's one line (from unlock_keys.py new-signing-key)
// Plain variable (optional):
//   PAYMENT_LINK_ID  plink_... of the $2.99 Payment Link; other checkouts on the account are refused

const PRODUCT = "SKD1:";

export default {
  async fetch(request, env) {
    const url = new URL(request.url);
    if (url.pathname === "/" || url.pathname === "/health") return text("ok");
    if (url.pathname !== "/thanks") return text("Not found", 404);
    const session = url.searchParams.get("session_id") || "";
    if (!/^cs_(live|test)_[A-Za-z0-9]+$/.test(session)) {
      return page("Missing order", "This page needs the link Stripe opens right after you pay. If you already paid, reply to your Stripe receipt email and we'll send your key.");
    }
    let paid;
    try {
      paid = await checkPaid(session, env);
    } catch (e) {
      return page("Please try again", "We could not reach Stripe just now. Reload this page in a minute. Your payment is safe.", 502);
    }
    if (!paid) {
      return page("Payment not found", "This order is not paid yet. If you just paid, reload in a minute. If it still fails, reply to your Stripe receipt email.", 402);
    }
    const key = await makeKey(env.SK_SIGNING_SEED, session);
    return keyPage(key);
  },
};

async function checkPaid(session, env) {
  const r = await fetch("https://api.stripe.com/v1/checkout/sessions/" + encodeURIComponent(session), {
    headers: { Authorization: "Bearer " + env.STRIPE_KEY },
  });
  if (r.status === 404) return false;
  if (!r.ok) throw new Error("stripe " + r.status);
  const s = await r.json();
  if (s.payment_status !== "paid" || s.status !== "complete") return false;
  if (env.PAYMENT_LINK_ID && s.payment_link !== env.PAYMENT_LINK_ID) return false;
  return true;
}

export async function makeKey(seedText, orderId) {
  const seed = unb64(String(seedText || "").trim());
  if (seed.length !== 32) throw new Error("SK_SIGNING_SEED is not a 32-byte key");
  // PKCS#8 wrapper for a raw Ed25519 seed.
  const pkcs8 = new Uint8Array([0x30, 0x2e, 0x02, 0x01, 0x00, 0x30, 0x05, 0x06, 0x03, 0x2b, 0x65, 0x70,
    0x04, 0x22, 0x04, 0x20, ...seed]);
  const key = await crypto.subtle.importKey("pkcs8", pkcs8, { name: "Ed25519" }, false, ["sign"]);
  const payload = new TextEncoder().encode(PRODUCT + orderId);
  const sig = new Uint8Array(await crypto.subtle.sign({ name: "Ed25519" }, key, payload));
  return "SK1-" + b64(payload) + "." + b64(sig);
}

function b64(bytes) {
  let s = "";
  for (const b of bytes) s += String.fromCharCode(b);
  return btoa(s).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
}

function unb64(text) {
  const s = text.replace(/-/g, "+").replace(/_/g, "/");
  const bin = atob(s + "=".repeat((4 - (s.length % 4)) % 4));
  return Uint8Array.from(bin, (c) => c.charCodeAt(0));
}

function text(body, status = 200) {
  return new Response(body, { status, headers: { "content-type": "text/plain; charset=utf-8" } });
}

function esc(s) {
  return s.replace(/[&<>"]/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;" }[c]));
}

function shell(title, inner, status = 200) {
  return new Response(`<!doctype html><html><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1"><meta name="robots" content="noindex">
<title>${esc(title)}</title><style>
body{font-family:system-ui,sans-serif;max-width:560px;margin:40px auto;padding:0 20px;line-height:1.5;color:#111}
h1{font-size:1.5em}.key{word-break:break-all;background:#f2f4f7;border-radius:10px;padding:14px;font-family:monospace;font-size:15px}
button{margin-top:14px;font-size:17px;padding:12px 20px;border-radius:10px;border:0;background:#1a73e8;color:#fff}
ol{padding-left:1.2em}</style></head><body>${inner}</body></html>`, {
    status,
    headers: { "content-type": "text/html; charset=utf-8", "cache-control": "no-store", "referrer-policy": "no-referrer" },
  });
}

function page(title, message, status = 400) {
  return shell(title, `<h1>${esc(title)}</h1><p>${esc(message)}</p>`, status);
}

function keyPage(key) {
  return shell("Your unlock key", `<h1>Thank you! 💙</h1>
<p>Here is your Secure Keyboard dictation unlock key:</p>
<div class="key" id="k">${esc(key)}</div>
<button onclick="navigator.clipboard.writeText(document.getElementById('k').textContent).then(()=>this.textContent='Copied')">Copy key</button>
<ol><li>Open Secure Keyboard settings.</li><li>Tap <b>Unlock dictation / enter key</b>.</li><li>Paste the key and tap <b>Unlock</b>.</li></ol>
<p>Save this page or the key. You can open this same link again any time to see it.</p>`);
}
