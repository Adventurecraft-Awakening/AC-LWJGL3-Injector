/*
 * Copyright (c) 2026 Adventurecraft-Awakening
 * SPDX-License-Identifier: MIT
 *
 * This file alone is also available under the MIT License, see LICENSES/MIT.txt.
 * The project as a whole is under the LGPL 2.1, see LICENSE.
 */
package com.github.zarzelcow.legacylwjgl3.implementation.sdl;

import org.lwjgl.opengl.Display;

/**
 * Converts between SDL window coordinates (points, y-axis down)
 * and LWJGL (pixels, y-axis up).
 */
final class SDLCoords {
    private SDLCoords() {
    }

    static float toLwjglX(float sdl_x) {
        return sdl_x * Display.getPixelScaleFactor();
    }

    static float toLwjglY(float sdl_y) {
        return Display.getHeight() - sdl_y * Display.getPixelScaleFactor();
    }

    static float toSdlX(float lwjgl_x) {
        return lwjgl_x / Display.getPixelScaleFactor();
    }

    static float toSdlY(float lwjgl_y) {
        return (Display.getHeight() - lwjgl_y) / Display.getPixelScaleFactor();
    }

    /**
     * A width, height or other distance. Unlike a position, it is not flipped.
     */
    static float toSdlLength(float lwjgl_length) {
        return lwjgl_length / Display.getPixelScaleFactor();
    }
}
