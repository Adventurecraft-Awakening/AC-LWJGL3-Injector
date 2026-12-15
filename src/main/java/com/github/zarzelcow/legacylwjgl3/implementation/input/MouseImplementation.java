package com.github.zarzelcow.legacylwjgl3.implementation.input;

import java.nio.ByteBuffer;
import java.nio.FloatBuffer;

import org.lwjgl.sdl.SDL_Event;

/**
 * @author Zarzelcow
 * @created 28/09/2022 - 8:58 PM
 */
public interface MouseImplementation {
	int getNativeCursorCapabilities();
	
    void createMouse();

    void destroyMouse();

    /**
     * Fills {@code coord_buffer} with the cursor position (x, y), the motion since the last poll
     * (dx, dy) and the wheel movement since the last poll, in LWJGL's float coordinates.
     */
    void pollMouse(FloatBuffer coord_buffer, ByteBuffer buttons_buffer);

    void readMouse(ByteBuffer readBuffer);

    void setCursorPosition(int x, int y);

    void grabMouse(boolean grab);

    boolean hasWheel();

    int getButtonCount();

    boolean isInsideWindow();

    /** Called by Display for every SDL event that is not a window event, while the mouse is created. */
    void handleMouseEvent(SDL_Event event);
}
