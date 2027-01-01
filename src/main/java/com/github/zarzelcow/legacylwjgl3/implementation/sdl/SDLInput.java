/*
 * Copyright (c) 2026 Adventurecraft-Awakening
 * SPDX-License-Identifier: MIT
 *
 * This file alone is also available under the MIT License, see LICENSES/MIT.txt.
 * The project as a whole is under the LGPL 2.1, see LICENSE.
 */
package com.github.zarzelcow.legacylwjgl3.implementation.sdl;

/**
 * The keyboard and mouse implementations. Keyboard and Mouse (org.lwjgl.input) drive them, and
 * Display (org.lwjgl.opengl) routes SDL events to them; this class sits outside both packages so
 * neither has to make them public.
 */
public final class SDLInput {
    public static final SDLKeyboardImplementation KEYBOARD = new SDLKeyboardImplementation();
    public static final SDLMouseImplementation MOUSE = new SDLMouseImplementation();

    private SDLInput() {
    }
}
