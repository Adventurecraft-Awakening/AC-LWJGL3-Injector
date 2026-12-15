package com.github.zarzelcow.legacylwjgl3.implementation.input;

import java.nio.ByteBuffer;

import org.lwjgl.sdl.SDL_Event;

/**
 * @author Zarzelcow
 * @created 28/09/2022 - 3:24 PM
 */
public interface KeyboardImplementation {
    void createKeyboard();

    void destroyKeyboard();

    void pollKeyboard(ByteBuffer keyDownBuffer);

    void readKeyboard(ByteBuffer readBuffer);

    /** Called by Display for every SDL event that is not a window event, while the keyboard is created. */
    void handleKeyboardEvent(SDL_Event event);

    /** Turns character events (and with them any IME or accent picker) on or off. */
    void setTextInputActive(boolean active);

    boolean isTextInputActive();

    /**
     * Where text is being edited, for placing the IME's candidate window: a rectangle in LWJGL
     * pixel coordinates (origin at the bottom left, y up), and the cursor's x offset in it.
     */
    void setTextInputArea(int x, int y, int width, int height, int cursor);
}
