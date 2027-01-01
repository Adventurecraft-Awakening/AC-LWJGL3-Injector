/*
 * Copyright (c) 2026 Adventurecraft-Awakening
 * SPDX-License-Identifier: MIT
 *
 * This file alone is also available under the MIT License, see LICENSES/MIT.txt.
 * The project as a whole is under the LGPL 2.1, see LICENSE.
 */
package org.lwjgl;

public class SDLException extends LWJGLException {

    public SDLException() {
        super();
    }

    public SDLException(String message) {
        super(message);
    }

    public SDLException(String message, Throwable cause) {
        super(message, cause);
    }

    public SDLException(Throwable cause) {
        super(cause);
    }
}
