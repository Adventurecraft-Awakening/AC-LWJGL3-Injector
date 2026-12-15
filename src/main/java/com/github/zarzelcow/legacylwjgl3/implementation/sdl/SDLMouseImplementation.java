package com.github.zarzelcow.legacylwjgl3.implementation.sdl;

import com.github.zarzelcow.legacylwjgl3.implementation.input.MouseImplementation;
import org.lwjgl.SDLUtil;
import org.lwjgl.input.Mouse;
import org.lwjgl.opengl.Display;
import org.lwjgl.opengl.EventQueue;
import org.lwjgl.sdl.SDL_Event;
import org.lwjgl.sdl.SDL_MouseButtonEvent;
import org.lwjgl.sdl.SDL_MouseMotionEvent;

import java.nio.ByteBuffer;
import java.nio.IntBuffer;

import static org.lwjgl.sdl.SDLEvents.*;
import static org.lwjgl.sdl.SDLHints.*;
import static org.lwjgl.sdl.SDLMouse.*;

public class SDLMouseImplementation implements MouseImplementation {
    /** The count the GLFW backend reported (GLFW_MOUSE_BUTTON_LAST + 1). */
    private static final int BUTTON_COUNT = 8;

    private long windowHandle;
    private boolean grabbed;

    private final EventQueue event_queue = new EventQueue(Mouse.EVENT_SIZE);

    private final ByteBuffer tmp_event = ByteBuffer.allocate(Mouse.EVENT_SIZE);

    private int last_x;
    private int last_y;
    private int accum_dx;
    private int accum_dy;
    private int accum_dz;
    /** Sub-pixel remainder of SDL's relative motion, carried into the next event. */
    private float rel_x;
    private float rel_y;
    private final byte[] button_states = new byte[BUTTON_COUNT];

    @Override
    public void createMouse() {
        this.windowHandle = Display.getHandle();

        // SDL's relative mode (used while grabbed) reads raw, unaccelerated motion where the
        // platform offers it. This hint applies the OS pointer settings instead.
        if (Mouse.getPrivilegedBoolean("org.lwjgl.input.Mouse.disableRawInput")) {
            SDLUtil.warnIfFailed(SDL_SetHint(SDL_HINT_MOUSE_RELATIVE_SYSTEM_SCALE, "1"),
                "SDL_SetHint(" + SDL_HINT_MOUSE_RELATIVE_SYSTEM_SCALE + ")");
        }
    }

    @Override
    public void destroyMouse() {
        // Nothing to unregister: Display stops routing events here once the mouse is destroyed.
        // Relative mode is kept, as the GLFW cursor mode was: Mouse.destroy() leaves
        // Mouse.isGrabbed() set, and Display reuses this window when it reconfigures.
    }

    @Override
    public void handleMouseEvent(SDL_Event event) {
        switch (event.type()) {
            case SDL_EVENT_MOUSE_BUTTON_DOWN, SDL_EVENT_MOUSE_BUTTON_UP -> {
                SDL_MouseButtonEvent buttonEvent = event.button();
                int button = translateButton(Byte.toUnsignedInt(buttonEvent.button()));
                byte state = buttonEvent.down() ? (byte) 1 : (byte) 0;
                putMouseEvent((byte) button, state, 0, System.nanoTime());
                if (button < button_states.length) {
                    button_states[button] = state;
                }
            }
            case SDL_EVENT_MOUSE_MOTION -> handleMotion(event.motion());
            case SDL_EVENT_MOUSE_WHEEL -> {
                // integer_y adds up fractional (trackpad) scrolling into whole steps.
                int dz = event.wheel().integer_y();
                if (dz != 0) {
                    accum_dz += dz;
                    putMouseEvent((byte) -1, (byte) 0, dz, System.nanoTime());
                }
            }
            default -> {
            }
        }
    }

    private void handleMotion(SDL_MouseMotionEvent motion) {
        // LWJGL's y axis points up, SDL's down.
        int x = (int) motion.x();
        int y = Display.getHeight() - 1 - (int) motion.y();
        long nanos = System.nanoTime();
        if (grabbed) {
            rel_x += motion.xrel();
            rel_y -= motion.yrel();
            int dx = (int) rel_x;
            int dy = (int) rel_y;
            rel_x -= dx;
            rel_y -= dy;
            if (dx != 0 || dy != 0) {
                accum_dx += dx;
                accum_dy += dy;
                putMouseEventWithCoords((byte) -1, (byte) 0, dx, dy, 0, nanos);
            }
        } else if (x != last_x || y != last_y) {
            putMouseEventWithCoords((byte) -1, (byte) 0, x, y, 0, nanos);
        }
        last_x = x;
        last_y = y;
    }

    /** SDL numbers buttons 1 = left, 2 = middle, 3 = right; LWJGL (like GLFW) 0 = left, 1 = right, 2 = middle. */
    private static int translateButton(int sdlButton) {
        return switch (sdlButton) {
            case SDL_BUTTON_LEFT -> 0;
            case SDL_BUTTON_RIGHT -> 1;
            case SDL_BUTTON_MIDDLE -> 2;
            default -> sdlButton - 1; // X1 = 3, X2 = 4, ...
        };
    }

    private void putMouseEvent(byte button, byte state, int dz, long nanos) {
        if (grabbed)
            putMouseEventWithCoords(button, state, 0, 0, dz, nanos);
        else
            putMouseEventWithCoords(button, state, last_x, last_y, dz, nanos);
    }

    private void putMouseEventWithCoords(byte button, byte state, int coord1, int coord2, int dz, long nanos) {
        tmp_event.clear();
        tmp_event.put(button).put(state).putInt(coord1).putInt(coord2).putInt(dz).putLong(nanos);
        tmp_event.flip();
        event_queue.putEvent(tmp_event);
    }

    private void reset() {
        this.event_queue.clearEvents();
        accum_dx = accum_dy = 0;
        rel_x = rel_y = 0;
    }

    @Override
    public void pollMouse(IntBuffer coord_buffer, ByteBuffer buttons_buffer) {
        if (grabbed) {
            coord_buffer.put(0, accum_dx);
            coord_buffer.put(1, accum_dy);
        } else {
            coord_buffer.put(0, last_x);
            coord_buffer.put(1, last_y);
        }
        coord_buffer.put(2, accum_dz);
        accum_dx = accum_dy = accum_dz = 0;
        for (int i = 0; i < button_states.length; i++)
            buttons_buffer.put(i, button_states[i]);
    }

    @Override
    public void readMouse(ByteBuffer readBuffer) {
        event_queue.copyEvents(readBuffer);
    }

    @Override
    public void setCursorPosition(int x, int y) {
        this.last_x = x;
        this.last_y = y;
        // In relative mode SDL only records the position, and moves the cursor there
        // when relative mode ends (Mouse.setGrabbed relies on that when ungrabbing).
        SDL_WarpMouseInWindow(this.windowHandle, x, Display.getHeight() - 1 - y);
    }

    @Override
    public void grabMouse(boolean grab) {
        // Where relative mode is unsupported the cursor stays free, but motion events still
        // carry deltas, so grabbed mode keeps working; LWJGL2 never failed here.
        SDLUtil.warnIfFailed(SDL_SetWindowRelativeMouseMode(this.windowHandle, grab),
            "SDL_SetWindowRelativeMouseMode(" + grab + ")");
        this.grabbed = grab;
        this.reset();
    }

    @Override
    public boolean hasWheel() {
        return true;
    }

    @Override
    public int getButtonCount() {
        return BUTTON_COUNT;
    }

    @Override
    public boolean isInsideWindow() {
        return SDL_GetMouseFocus() == this.windowHandle;
    }

    @Override
    public int getNativeCursorCapabilities() {
        return 0;
    }
}
