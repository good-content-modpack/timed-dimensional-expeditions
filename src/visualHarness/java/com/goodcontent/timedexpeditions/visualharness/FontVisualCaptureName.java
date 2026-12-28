package com.goodcontent.timedexpeditions.visualharness;

final class FontVisualCaptureName {
    static final String SHUTDOWN = "__shutdown__";
    private FontVisualCaptureName() {}

    static boolean isScreenshot(String name) {
        return !SHUTDOWN.equals(name) && name.matches("[a-z0-9_-]{1,48}");
    }
}
