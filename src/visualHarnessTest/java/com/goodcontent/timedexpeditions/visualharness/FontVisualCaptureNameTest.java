package com.goodcontent.timedexpeditions.visualharness;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class FontVisualCaptureNameTest {
    @Test void photoNamesCannotUseQuitControl() {
        assertTrue(FontVisualCaptureName.isScreenshot("font_ready-01"));
        assertFalse(FontVisualCaptureName.isScreenshot(FontVisualCaptureName.SHUTDOWN));
        assertFalse(FontVisualCaptureName.isScreenshot("../font_ready"));
        assertFalse(FontVisualCaptureName.isScreenshot("x".repeat(49)));
    }
}
