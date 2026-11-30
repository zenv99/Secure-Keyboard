/*
 * Copyright (C) 2010 The Android Open Source Project
 * modified
 * SPDX-License-Identifier: Apache-2.0 AND GPL-3.0-only
 */

package helium314.keyboard.keyboard;

/**
 * This class handles key detection.
 */
public class KeyDetector {
    private final int mKeyHysteresisDistanceSquared;
    private final int mKeyHysteresisDistanceForSlidingModifierSquared;

    private Keyboard mKeyboard;
    private int mCorrectionX;
    private int mCorrectionY;
    private boolean mAdaptive;

    public KeyDetector() {
        this(0.0f /* keyHysteresisDistance */, 0.0f /* keyHysteresisDistanceForSlidingModifier */);
    }

    /**
     * Key detection object constructor with key hysteresis distances.
     *
     * @param keyHysteresisDistance if the pointer movement distance is smaller than this, the
     * movement will not be handled as meaningful movement. The unit is pixel.
     * @param keyHysteresisDistanceForSlidingModifier the same parameter for sliding input that
     * starts from a modifier key such as shift and symbols key.
     */
    public KeyDetector(final float keyHysteresisDistance,
            final float keyHysteresisDistanceForSlidingModifier) {
        mKeyHysteresisDistanceSquared = (int)(keyHysteresisDistance * keyHysteresisDistance);
        mKeyHysteresisDistanceForSlidingModifierSquared = (int)(
                keyHysteresisDistanceForSlidingModifier * keyHysteresisDistanceForSlidingModifier);
    }

    public void setKeyboard(final Keyboard keyboard, final float correctionX,
            final float correctionY) {
        if (keyboard == null) {
            throw new NullPointerException();
        }
        mCorrectionX = (int)correctionX;
        mCorrectionY = (int)correctionY;
        mKeyboard = keyboard;
    }

    public int getKeyHysteresisDistanceSquared(final boolean isSlidingFromModifier) {
        return isSlidingFromModifier
                ? mKeyHysteresisDistanceForSlidingModifierSquared : mKeyHysteresisDistanceSquared;
    }

    /** If set, the on-device learned tap offset (see {@link TouchAdapter}) is added to touches. */
    public void setAdaptive(final boolean adaptive) {
        mAdaptive = adaptive;
    }

    /** View coordinate converted into the keyboard's own space, before the learned tap shift. */
    public int getLayoutX(final int x) {
        return x + mCorrectionX;
    }

    /** View coordinate converted into the keyboard's own space, before the learned tap shift. */
    public int getLayoutY(final int y) {
        return y + mCorrectionY;
    }

    public int getTouchX(final int x) {
        final boolean learn = mAdaptive && mKeyboard != null
                && helium314.keyboard.latin.TypingAddons.hitTesting();
        final int learned = learn ? TouchAdapter.offsetX(mKeyboard.mMostCommonKeyWidth) : 0;
        return getLayoutX(x) + learned;
    }

    // TODO: Remove vertical correction.
    public int getTouchY(final int y) {
        final boolean learn = mAdaptive && mKeyboard != null
                && helium314.keyboard.latin.TypingAddons.hitTesting();
        final int learned = learn ? TouchAdapter.offsetY(mKeyboard.mMostCommonKeyHeight) : 0;
        return getLayoutY(y) + learned;
    }

    public Keyboard getKeyboard() {
        return mKeyboard;
    }

    public boolean alwaysAllowsKeySelectionByDraggingFinger() {
        return false;
    }

    /** Stock HeliBoard hit test: proximity cell, no learned shift, no space or next-key rules. */
    private Key detectHitKeyStock(final int x, final int y) {
        final int touchX = getTouchX(x);
        final int touchY = getTouchY(y);
        int minDistance = Integer.MAX_VALUE;
        Key primaryKey = null;
        for (final Key key: mKeyboard.getNearestKeys(touchX, touchY)) {
            if (!key.isOnKey(touchX, touchY)) {
                continue;
            }
            final int distance = key.squaredDistanceToEdge(touchX, touchY);
            if (distance > minDistance) {
                continue;
            }
            if (primaryKey == null || distance < minDistance
                    || key.getCode() > primaryKey.getCode()) {
                minDistance = distance;
                primaryKey = key;
            }
        }
        return primaryKey;
    }

    /**
     * Detect the key whose hitbox the touch point is in.
     *
     * @param x The x-coordinate of a touch point
     * @param y The y-coordinate of a touch point
     * @return the key that the touch point hits.
     */
    public Key detectHitKey(final int x, final int y) {
        if (mKeyboard == null) {
            return null;
        }
        if (!helium314.keyboard.latin.TypingAddons.hitTesting()) {
            return detectHitKeyStock(x, y);
        }
        final int touchX = getTouchX(x);
        final int touchY = getTouchY(y);
        // A finger that is on the space bar is a space. The learned tap shift is for letters and
        // must never push a space tap up into c, v, b, n or m.
        final Key spaceUnderFinger = mKeyboard.getKey(helium314.keyboard.latin.common.Constants.CODE_SPACE);
        if (spaceUnderFinger != null && spaceUnderFinger.isOnKey(getLayoutX(x), getLayoutY(y))
                && spaceUnderFinger.squaredDistanceToEdge(getLayoutX(x), getLayoutY(y)) == 0) {
            // Mid-word, the top edge of the space bar under a likely next letter is that letter.
            return SpaceBoundary.adjust(mKeyboard, spaceUnderFinger, getLayoutX(x), getLayoutY(y));
        }

        int minDistance = Integer.MAX_VALUE;
        Key primaryKey = null;
        // Every key, not only the proximity cell. A crowded cell used to omit the letter
        // under the finger, and the tap produced nothing.
        final java.util.List<Key> candidates = mKeyboard.getSortedKeys();
        for (final Key key: candidates) {
            if (key.isSpacer()) continue;
            // An edge key always has its enlarged hitbox to respond to an event that occurred in
            // the empty area around the key. (@see Key#markAsLeftEdge(KeyboardParams)} etc.)
            if (!key.isOnKey(touchX, touchY)) {
                continue;
            }
            final int distance = key.squaredDistanceToEdge(touchX, touchY);
            // A higher key code must not steal a tap that is closer to another key.
            // The period (code 46) used to win every overlap with enter (code 10), so
            // a tap on the check did nothing useful.
            if (primaryKey == null || distance < minDistance
                    || (distance == minDistance && key.getCode() > primaryKey.getCode())) {
                minDistance = distance;
                primaryKey = key;
            }
        }
        // The period key sits against the space bar. A tap on its space-bar side is a space,
        // not a period or the colon a long-press of that key would insert.
        if (primaryKey != null && primaryKey.getCode() == helium314.keyboard.latin.common.Constants.CODE_PERIOD) {
            final Key space = mKeyboard.getKey(helium314.keyboard.latin.common.Constants.CODE_SPACE);
            if (space != null && SpaceBarHit.prefersSpace(
                    touchX, primaryKey.getHitBox().left, primaryKey.getHitBox().right)) {
                primaryKey = space;
            }
        }
        // Likely next letters claim the gap. A tap still inside its own key is left alone.
        if (primaryKey != null) {
            primaryKey = NextKeyBias.prefer(mKeyboard, primaryKey, touchX, touchY);
        }
        // After a complete word, the bottom edge of c, v, b, n or m is the space bar.
        if (primaryKey != null) {
            primaryKey = SpaceBoundary.adjust(mKeyboard, primaryKey, getLayoutX(x), getLayoutY(y));
        }
        return primaryKey;
    }
}
