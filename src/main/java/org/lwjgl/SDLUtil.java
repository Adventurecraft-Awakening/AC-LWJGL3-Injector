package org.lwjgl;

import org.lwjgl.sdl.SDLError;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

public final class SDLUtil {

    /**
     * SDL's last error, or a placeholder when it has none. SDL keeps the message until the next
     * failure, so it is only about the call that just failed if that call sets one.
     */
    public static String lastError() {
        String msg = SDLError.SDL_GetError();
        return msg == null || msg.isEmpty() ? "(SDL gave no reason)" : msg;
    }

    public static void throwCurrent() {
        throw new IllegalStateException(lastError());
    }

    /** Throws if SDL has an error set. Only meaningful after {@code SDL_ClearError()}: errors persist. */
    public static void throwIfError() {
        String msg = SDLError.SDL_GetError();
        if (msg != null && !msg.isEmpty()) {
            throw new IllegalStateException(msg);
        }
    }

    public static <T> @Nonnull T throwIfNull(@Nullable T value) {
        if (value == null) {
            throwCurrent();
        }
        return value;
    }

    /** For SDL calls an LWJGL2 operation cannot do without: throws LWJGLException, as LWJGL2 did. */
    public static void require(boolean success, String call) throws LWJGLException {
        if (!success) {
            throw new LWJGLException(call + " failed: " + lastError());
        }
    }

    /**
     * For SDL calls the game can run without, where LWJGL2 never failed (window position, icon,
     * swap interval, ...): logs the failure instead of throwing. Returns {@code success}.
     */
    public static boolean warnIfFailed(boolean success, String call) {
        if (!success) {
            LWJGLUtil.LOGGER.log(System.Logger.Level.WARNING, "{0} failed: {1}", call, lastError());
        }
        return success;
    }
}
