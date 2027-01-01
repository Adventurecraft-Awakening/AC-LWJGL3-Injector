/*
 * Copyright (c) 2026 Adventurecraft-Awakening
 * SPDX-License-Identifier: MIT
 *
 * This file alone is also available under the MIT License, see LICENSES/MIT.txt.
 * The project as a whole is under the LGPL 2.1, see LICENSE.
 */
package org.lwjgl;

import org.lwjgl.sdl.SDLError;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.lang.System.Logger;

public final class SDLUtil {

    /**
     * Throw, even if there is no SDL error.
     */
    public static void throwCurrent() throws SDLException {
        throw new SDLException(SDLError.SDL_GetError());
    }

    /**
     * Throws the last SDL error, if one is set.
     */
    public static void throwIfError() throws SDLException {
        String msg = SDLError.SDL_GetError();
        if (msg != null && !msg.isEmpty()) {
            throw new SDLException(msg);
        }
    }

    /**
     * Throws the last SDL error, if {@code value} is null.
     *
     * @return Forwards {@code value}
     */
    public static <T> @Nonnull T throwIfNull(@Nullable T value) throws SDLException {
        if (value == null) {
            throwCurrent();
        }
        return value;
    }

    /**
     * Guard for calls that LWJGL2 can throw at.
     *
     * @see #failureProbe
     */
    public static void require(boolean success) throws SDLException {
        if (!success) {
            throw new SDLException(failureProbe(null));
        }
    }

    /**
     * Like {@link #require(boolean)},
     * with {@code detail} (such as argument values) in the message.
     *
     * @see #require(boolean)
     * @see #failureProbe
     */
    public static void require(boolean success, String detail) throws SDLException {
        if (!success) {
            throw new SDLException(failureProbe(detail));
        }
    }

    /**
     * LWJGL2 never failed for certain methods (window position, icon, swap interval, ...):
     * log the failure instead of throwing.
     *
     * @return Forwards {@code success}.
     * @see #failureProbe
     */
    public static boolean warnIfFailed(boolean success) {
        if (!success) {
            LWJGLUtil.LOGGER.log(Logger.Level.WARNING, failureProbe(null));
        }
        return success;
    }

    /**
     * Like {@link #warnIfFailed(boolean)},
     * with {@code detail} (such as argument values) in the message.
     *
     * @return Forwards {@code success}.
     * @see #failureProbe
     */
    public static boolean warnIfFailed(boolean success, String detail) {
        if (!success) {
            LWJGLUtil.LOGGER.log(Logger.Level.WARNING, failureProbe(detail));
        }
        return success;
    }

    /**
     * @return The location of the caller, skipping {@code skip} frames.
     */
    private static String failureProbe(@Nullable String detail, int skip) {
        String location = StackWalker.getInstance().walk(frames -> frames
            .skip(skip + 1)
            .findFirst()
            .map(frame -> frame.toStackTraceElement().toString())
            .orElse("an unknown location"));
        String context = detail != null ? " (" + detail + ")" : "";
        String error = SDLError.SDL_GetError();
        String reason = error != null && !error.isEmpty() ? (": " + error) : "";
        return "SDL call failed at " + location + context + reason;
    }

    /**
     * @return Location of the direct caller ancestor (caller of caller).
     */
    private static String failureProbe(@Nullable String detail) {
        return failureProbe(detail, 2);
    }
}
