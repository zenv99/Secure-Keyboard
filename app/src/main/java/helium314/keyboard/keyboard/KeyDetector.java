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
    /** Test only: a vertical shift added to every touch, as a large learned tap offset would. */
    private int mTestShiftY;

    @androidx.annotation.VisibleForTesting
    public void setTestShiftY(final int shiftY) {
        mTestShiftY = shiftY;
    }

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
        final int learned = (mAdaptive && mKeyboard != null) ? TouchAdapter.offsetX(mKeyboard.mMostCommonKeyWidth) : 0;
        return getLayoutX(x) + learned;
    }

    // TODO: Remove vertical correction.
    public int getTouchY(final int y) {
        final int learned = (mAdaptive && mKeyboard != null) ? TouchAdapter.offsetY(mKeyboard.mMostCommonKeyHeight) : 0;
        return getLayoutY(y) + learned + mTestShiftY;
    }

    public Keyboard getKeyboard() {
        return mKeyboard;
    }

    public boolean alwaysAllowsKeySelectionByDraggingFinger() {
        return false;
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
        final int touchX = getTouchX(x);
        final int touchY = getTouchY(y);
        // A finger that is on the space bar is a space. The learned tap shift is for letters and
        // must never push a space tap up into c, v, b, n or m.
        final Key spaceUnderFinger = mKeyboard.getKey(helium314.keyboard.latin.common.Constants.CODE_SPACE);
        if (spaceUnderFinger != null && spaceUnderFinger.isOnKey(getLayoutX(x), getLayoutY(y))
                && spaceUnderFinger.squaredDistanceToEdge(getLayoutX(x), getLayoutY(y)) == 0) {
            return spaceUnderFinger;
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
        // Zen (Nov 27): space taps kept landing on b and v ("hekoobwgatviy"). The low edge of
        // the letters right above the space bar now counts as space.
        if (primaryKey != null && primaryKey.getCode() != helium314.keyboard.latin.common.Constants.CODE_SPACE
                && Character.isLetter(primaryKey.getCode())) {
            final Key space = mKeyboard.getKey(helium314.keyboard.latin.common.Constants.CODE_SPACE);
            if (space != null && SpaceBarHit.claimsLetterEdge(Character.toLowerCase((char) primaryKey.getCode()), touchX, touchY, space.getX(),
                    space.getX() + space.getWidth(), space.getY(), primaryKey.getY() + primaryKey.getHeight(),
                    mKeyboard.mMostCommonKeyHeight)) {
                primaryKey = space;
            }
        }
        // A touch inside a letter's visible face is that letter, whatever the learned tap shift,
        // the gap logic or the space bar say. Zen (Nov 28): "think" came out "this k": a low tap
        // on n, pushed down by the shift, landed on the space bar. Only a neighbour in the same
        // row may still win through the horizontal shift.
        final Key face = letterFaceAt(getLayoutX(x), getLayoutY(y));
        if (face != null && primaryKey != face
                && (primaryKey == null || primaryKey.getCode() == helium314.keyboard.latin.common.Constants.CODE_SPACE
                    || primaryKey.getY() != face.getY())) {
            return face;
        }
        return primaryKey;
    }

    /** The letter key whose visible face holds this layout point, or null. */
    private Key letterFaceAt(final int layoutX, final int layoutY) {
        for (final Key key : mKeyboard.getSortedKeys()) {
            if (key.isSpacer() || !Character.isLetter(key.getCode())) continue;
            if (layoutX >= key.getX() && layoutX < key.getX() + key.getWidth()
                    && layoutY >= key.getY() && layoutY < key.getY() + key.getHeight()) {
                return key;
            }
        }
        return null;
    }
}
