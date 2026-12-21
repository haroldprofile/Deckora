package com.harold.tvremote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FullScreenKeyboardModeTest {

    @Test
    fun fullScreenModeEntriesAndLandscapeOrientationPolicy() {
        assertEquals(
            listOf(
                FullScreenMode.NONE,
                FullScreenMode.REMOTE,
                FullScreenMode.KEYBOARD,
                FullScreenMode.KEYBOARD_TOUCHPAD,
                FullScreenMode.TOUCHPAD
            ),
            FullScreenMode.values().toList()
        )

        assertFalse(isLandscapeFullScreenMode(FullScreenMode.NONE))
        assertFalse(isLandscapeFullScreenMode(FullScreenMode.REMOTE))
        assertTrue(isLandscapeFullScreenMode(FullScreenMode.KEYBOARD))
        assertTrue(isLandscapeFullScreenMode(FullScreenMode.KEYBOARD_TOUCHPAD))
        assertFalse(isLandscapeFullScreenMode(FullScreenMode.TOUCHPAD))

        // 180-degree rotation applies when either forceRotate180 or rotateUi180 is active in landscape modes
        assertFalse(isLandscapeRotation180Active(FullScreenMode.NONE, forceRotate180 = true, rotateUi180 = true))
        assertFalse(isLandscapeRotation180Active(FullScreenMode.REMOTE, forceRotate180 = true, rotateUi180 = true))
        assertFalse(isLandscapeRotation180Active(FullScreenMode.TOUCHPAD, forceRotate180 = true, rotateUi180 = false))
        assertFalse(isLandscapeRotation180Active(FullScreenMode.KEYBOARD, forceRotate180 = false, rotateUi180 = false))
        assertTrue(isLandscapeRotation180Active(FullScreenMode.KEYBOARD, forceRotate180 = true, rotateUi180 = false))
        assertTrue(isLandscapeRotation180Active(FullScreenMode.KEYBOARD_TOUCHPAD, forceRotate180 = false, rotateUi180 = true))
        assertTrue(isLandscapeRotation180Active(FullScreenMode.KEYBOARD_TOUCHPAD, forceRotate180 = true, rotateUi180 = true))
    }

    @Test
    fun touchpadGestureMathScalesDeltaClassifiesClicksAndPreservesCanonicalScrollSign() {
        assertEquals(3 to -6, TouchpadGestureMath.scaleCursorDelta(2.2f, -4.1f, dpi = 1.5f))
        // DPI is clamped to [0.5, 3.0]
        assertEquals(5 to -5, TouchpadGestureMath.scaleCursorDelta(10f, -10f, dpi = 0.1f))
        assertEquals(30 to -30, TouchpadGestureMath.scaleCursorDelta(10f, -10f, dpi = 9.0f))

        assertFalse(TouchpadGestureMath.hasExceededTouchSlop(100f, 100f, 104f, 105f, touchSlopPx = 6f))
        assertTrue(TouchpadGestureMath.hasExceededTouchSlop(100f, 100f, 107f, 100f, touchSlopPx = 6f))
        assertTrue(TouchpadGestureMath.hasExceededTouchSlop(100f, 100f, 100f, 93f, touchSlopPx = 6f))

        assertEquals(TouchpadPointerAction.LEFT_CLICK_OR_OK, TouchpadGestureMath.classifyTapOrLongPress(0L))
        assertEquals(TouchpadPointerAction.LEFT_CLICK_OR_OK, TouchpadGestureMath.classifyTapOrLongPress(449L))
        assertEquals(TouchpadPointerAction.RIGHT_CLICK_OR_BACK, TouchpadGestureMath.classifyTapOrLongPress(450L))
        assertEquals(TouchpadPointerAction.RIGHT_CLICK_OR_BACK, TouchpadGestureMath.classifyTapOrLongPress(900L))

        assertEquals(TouchpadPointerAction.MOVE_CURSOR, TouchpadGestureMath.moveAction(dragLock = false))
        assertEquals(TouchpadPointerAction.DRAG_LEFT, TouchpadGestureMath.moveAction(dragLock = true))

        // Canonical scroll sign: > 0 scroll up, < 0 scroll down
        val (s0, acc0) = TouchpadGestureMath.consumeScrollSteps(0f, 10f, stepPx = 18f)
        assertEquals(0, s0)
        assertEquals(10f, acc0, 0.001f)

        val (sUp, acc1) = TouchpadGestureMath.consumeScrollSteps(acc0, 30f, stepPx = 18f)
        assertEquals(2, sUp)
        assertEquals(4f, acc1, 0.001f)

        val (sDown, acc2) = TouchpadGestureMath.consumeScrollSteps(0f, -40f, stepPx = 18f)
        assertEquals(-2, sDown)
        assertEquals(-4f, acc2, 0.001f)
    }

    @Test
    fun fullScreenTouchpadStateTracksTapLongPressScrollAndDragLockTransitions() {
        // 1. Normal single-finger tap & long press without drag lock
        val idle = FullScreenTouchpadState(dragLock = false)
        val started = idle.onGestureStart(pcInput = true)
        assertTrue(started.pointerDown)
        assertFalse(started.dragHeld)

        val (afterTap, tapAction) = started.onGestureEnd(elapsedMs = 120L)
        assertFalse(afterTap.pointerDown)
        assertEquals(TouchpadPointerAction.LEFT_CLICK_OR_OK, tapAction)

        val (_, longPressAction) = idle.onGestureStart(pcInput = true).onGestureEnd(elapsedMs = 460L)
        assertEquals(TouchpadPointerAction.RIGHT_CLICK_OR_BACK, longPressAction)

        // 2. Single-finger move beyond slop emits MOVE_CURSOR and suppresses tap click on release
        val (movedState, moveAction) = started.onSingleFingerMove(exceededSlop = true)
        assertEquals(TouchpadPointerAction.MOVE_CURSOR, moveAction)
        val (_, afterMoveRelease) = movedState.onGestureEnd(elapsedMs = 100L)
        assertEquals(TouchpadPointerAction.NONE, afterMoveRelease)

        // 3. Two-finger vertical drag emits scroll steps and suppresses single-finger click on release
        val (twoFingerStart, shouldReleaseFromIdle) = started.onPointerCountChanged(2)
        assertFalse(shouldReleaseFromIdle)
        val (afterScroll, steps) = twoFingerStart.onTwoFingerVerticalDrag(deltaY = -38f, stepPx = 18f)
        assertEquals(-2, steps)
        assertTrue(afterScroll.moved)
        assertEquals(2, afterScroll.maxPointers)
        val (afterTwoFingerEnd, twoFingerReleaseAction) = afterScroll.onGestureEnd(elapsedMs = 150L)
        assertEquals(TouchpadPointerAction.NONE, twoFingerReleaseAction)
        assertEquals(0, afterTwoFingerEnd.maxPointers)

        // 4. Drag lock holds left button on PC gesture start, emits DRAG_LEFT on move, and releases cleanly
        val dragLocked = idle.toggleDragLock()
        assertTrue(dragLocked.dragLock)
        val dragStart = dragLocked.onGestureStart(pcInput = true)
        assertTrue(dragStart.dragHeld)
        val (dragMoved, dragAction) = dragStart.onSingleFingerMove(exceededSlop = true)
        assertEquals(TouchpadPointerAction.DRAG_LEFT, dragAction)
        val (dragEnded, dragReleaseAction) = dragMoved.onGestureEnd(elapsedMs = 200L)
        assertFalse(dragEnded.dragHeld)
        assertEquals(TouchpadPointerAction.NONE, dragReleaseAction)

        // TV mode does not hold mouse button even if dragLock is toggled
        val tvDragStart = dragLocked.onGestureStart(pcInput = false)
        assertFalse(tvDragStart.dragHeld)

        // Toggling drag lock off clears any held state
        val unlocked = dragStart.toggleDragLock()
        assertFalse(unlocked.dragLock)
        assertFalse(unlocked.dragHeld)
    }

    @Test
    fun dragLockReleasesHeldDragBeforeTwoFingerScrollWithoutDuplicateMouseUp() {
        val dragLocked = FullScreenTouchpadState(dragLock = true)
        val dragStart = dragLocked.onGestureStart(pcInput = true)
        assertTrue(dragStart.dragHeld)

        // User drags 1 finger briefly, then places a second finger to scroll
        val (afterDragMove, moveAction) = dragStart.onSingleFingerMove(exceededSlop = true)
        assertEquals(TouchpadPointerAction.DRAG_LEFT, moveAction)
        assertTrue(afterDragMove.dragHeld)

        // Transition into 2-finger scroll must signal exactly one mouseUp release and clear dragHeld
        val (enteredScroll, shouldReleaseDrag) = afterDragMove.onPointerCountChanged(2)
        assertTrue(shouldReleaseDrag)
        assertFalse(enteredScroll.dragHeld)
        assertTrue(enteredScroll.moved)
        assertEquals(2, enteredScroll.maxPointers)

        // Subsequent 2-finger scroll frames must NOT request another release
        val (stillScrolling, secondShouldRelease) = enteredScroll.onPointerCountChanged(2)
        assertFalse(secondShouldRelease)
        assertFalse(stillScrolling.dragHeld)

        val (afterScroll, scrollSteps) = stillScrolling.onTwoFingerVerticalDrag(deltaY = 40f, stepPx = 18f)
        assertEquals(2, scrollSteps)
        assertFalse(afterScroll.dragHeld)

        // Lifting back to 1 finger or releasing all fingers must not emit a tap click or duplicate mouseUp
        val (backToOne, thirdShouldRelease) = afterScroll.onPointerCountChanged(1)
        assertFalse(thirdShouldRelease)
        assertFalse(backToOne.dragHeld)
        val (afterMovePostScroll, postScrollAction) = backToOne.onSingleFingerMove(exceededSlop = false)
        assertEquals(TouchpadPointerAction.MOVE_CURSOR, postScrollAction)
        assertFalse(afterMovePostScroll.dragHeld)

        val (ended, endAction) = afterMovePostScroll.onGestureEnd(elapsedMs = 120L)
        assertFalse(ended.dragHeld)
        assertEquals(TouchpadPointerAction.NONE, endAction)
    }
}
