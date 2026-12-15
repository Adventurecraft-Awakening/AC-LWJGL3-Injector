package org.lwjgl;

import org.lwjgl.sdl.SDLError;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

public final class SDLUtil {

    public static void throwCurrent() {
        throw new IllegalStateException(SDLError.SDL_GetError());
    }

    public static void throwIfError() {
        String msg = SDLError.SDL_GetError();
        if (msg != null) {
            throw new IllegalStateException(msg);
        }
    }

    public static <T> @Nonnull T throwIfNull(@Nullable T value) {
        if (value == null) {
            throwCurrent();
        }
        return value;
    }
}
