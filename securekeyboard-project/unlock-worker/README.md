# Unlock page (Cloudflare Worker)

After a $2.99 Stripe payment, Stripe opens `/thanks?session_id=...`. The worker checks with
Stripe that the checkout was paid and shows an SK1 key that the app checks offline.

Set the Payment Link's after-payment redirect to:
`https://<worker>.workers.dev/thanks?session_id={CHECKOUT_SESSION_ID}`

Secrets, set in Cloudflare only (Worker > Settings > Variables and Secrets):
- `STRIPE_KEY`: restricted key with read access to Checkout Sessions only
- `SK_SIGNING_SEED`: the one line in the private signing key file

Optional plain variable: `PAYMENT_LINK_ID` (plink_...) to accept only the unlock link.
