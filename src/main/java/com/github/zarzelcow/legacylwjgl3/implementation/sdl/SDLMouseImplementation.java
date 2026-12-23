package com.github.zarzelcow.legacylwjgl3.implementation.sdl;

import org.lwjgl.LWJGLUtil;
import org.lwjgl.SDLUtil;
import org.lwjgl.input.Mouse;
import org.lwjgl.opengl.Display;
import org.lwjgl.opengl.EventQueue;
import org.lwjgl.sdl.SDL_Event;
import org.lwjgl.sdl.SDL_MouseButtonEvent;
import org.lwjgl.sdl.SDL_MouseMotionEvent;
import org.lwjgl.sdl.SDL_MouseWheelEvent;
import org.lwjgl.system.Platform;

import java.nio.ByteBuffer;
import java.nio.FloatBuffer;

import static com.github.zarzelcow.legacylwjgl3.implementation.sdl.SDLCoords.*;
import static org.lwjgl.sdl.SDLEvents.*;
import static org.lwjgl.sdl.SDLHints.*;
import static org.lwjgl.sdl.SDLKeyboard.SDL_GetKeyboardFocus;
import static org.lwjgl.sdl.SDLKeyboard.SDL_GetModState;
import static org.lwjgl.sdl.SDLKeycode.SDL_KMOD_GUI;
import static org.lwjgl.sdl.SDLMouse.*;

public class SDLMouseImplementation {
    /**
     * The count the GLFW backend reported (GLFW_MOUSE_BUTTON_LAST + 1).
     */
    private static final int BUTTON_COUNT = 8;

    /**
     * Longest span of motion merged into one event, using event timestamps.
     */
    private static final long MAX_MERGE_NANOS = 500_000;

    private long windowHandle;

    /** Whether the game has the mouse grabbed (Mouse.setGrabbed). */
    private boolean grabbed;
    /**
     * Grabbed, but relative mode is off and motion is ignored while Cmd is held; only on macOS.
     * There relative mode freezes the cursor for every app, so the crosshair of Cmd+Shift+4 could
     * not move: the overlay does not take focus, which is when SDL would end relative mode itself.
     */
    private boolean grab_paused;

    private final EventQueue event_queue = new EventQueue("Mouse", Mouse.EVENT_SIZE);

    private final ByteBuffer tmp_event = ByteBuffer.allocate(Mouse.EVENT_SIZE);

    /**
     * Cursor position in LWJGL's float coordinates: x from the window's left edge, y from its
     * bottom edge ({@code height - sdl_y}). Mouse derives LWJGL2's int coordinates from these.
     */
    private float last_x;
    private float last_y;
    /**
     * Motion since the last poll; SDL's relative motion, with y flipped.
     */
    private float accum_dx;
    private float accum_dy;
    private float accum_dz;
    private final byte[] button_states = new byte[BUTTON_COUNT];

    /**
     * Motion not queued yet. A high-poll-rate mouse sends thousands of motion events a second,
     * which would overflow the event queue and push out clicks; motion is merged into one event
     * instead, queued before the next button or wheel event or when the game reads events.
     */
    private boolean motion_pending;
    /**
     * Motion summed since the last queued event; the event's position is last_x/last_y.
     */
    private float pending_dx;
    private float pending_dy;
    /**
     * SDL timestamp of the latest motion in the pending event; the event's time.
     */
    private long pending_nanos;
    /**
     * SDL timestamp of the first motion in the pending event.
     */
    private long pending_start_timestamp;

    public void createMouse() {
        this.windowHandle = Display.getHandle();

        // SDL's relative mode (used while grabbed) reads raw, unaccelerated motion where the
        // platform offers it. This hint applies the OS pointer settings instead.
        if (Mouse.getPrivilegedBoolean("org.lwjgl.input.Mouse.disableRawInput")) {
            SDLUtil.warnIfFailed(SDL_SetHint(SDL_HINT_MOUSE_RELATIVE_SYSTEM_SCALE, "1"),
                SDL_HINT_MOUSE_RELATIVE_SYSTEM_SCALE);
        }
    }

    public void destroyMouse() {
        // Nothing to unregister: Display stops routing events here once the mouse is destroyed.
        // Relative mode is kept, as the GLFW cursor mode was: Mouse.destroy() leaves
        // Mouse.isGrabbed() set, and Display reuses this window when it reconfigures.
    }

    /** Called by Display for every SDL event that is not a window event, while the mouse is created. */
    public void handleMouseEvent(SDL_Event event) {
        switch (event.type()) {
            case SDL_EVENT_MOUSE_BUTTON_DOWN, SDL_EVENT_MOUSE_BUTTON_UP -> {
                SDL_MouseButtonEvent buttonEvent = event.button();
                int button = translateButton(Byte.toUnsignedInt(buttonEvent.button()));
                byte state = buttonEvent.down() ? (byte) 1 : (byte) 0;
                if (state == 0 && button < button_states.length && button_states[button] == 0) {
                    return; // releaseAllButtons already released it
                }
                // Motion before the click keeps the position it had.
                flushMotion();
                // Take the click's position from the click: on macOS, a click on a window
                // without keyboard focus carries its own position, which no motion event reported.
                last_x = toLwjglX(buttonEvent.x());
                last_y = toLwjglY(buttonEvent.y());
                putMouseEvent((byte) button, state, 0, buttonEvent.timestamp());
                if (button < button_states.length) {
                    button_states[button] = state;
                }
            }
            case SDL_EVENT_MOUSE_MOTION -> handleMotion(event.motion());
            case SDL_EVENT_MOUSE_WHEEL -> {
                // Fractional on trackpads; Mouse adds it up into whole steps for the int API,
                // the same way SDL computes integer_y.
                SDL_MouseWheelEvent wheelEvent = event.wheel();
                float dz = wheelEvent.y();
                if (dz != 0) {
                    accum_dz += dz;
                    putMouseEvent((byte) -1, (byte) 0, dz, wheelEvent.timestamp());
                }
            }
            default -> {
            }
        }
    }

    /**
     * Called by Display when the window loses focus. SDL then releases held keys but not mouse
     * buttons, and in relative mode a button let go over another window is not reported.
     */
    public void releaseAllButtons(long nanos) {
        for (int button = 0; button < button_states.length; button++) {
            if (button_states[button] != 0) {
                button_states[button] = 0;
                putMouseEvent((byte) button, (byte) 0, 0, nanos);
            }
        }
    }

    private void handleMotion(SDL_MouseMotionEvent motion) {
        // The cursor is in use by a system shortcut, not turning the camera.
        if (grab_paused) {
            return;
        }
        // Timestamp says when the motion happened.
        long timestamp = motion.timestamp();
        if (motion_pending && timestamp - pending_start_timestamp >= MAX_MERGE_NANOS) {
            flushMotion();
        }
        // Deltas stay unscaled, so mouse-look speed does not depend on the display's density.
        float x = toLwjglX(motion.x());
        float y = toLwjglY(motion.y());
        float dx = motion.xrel();
        float dy = -motion.yrel();

        if (dx != 0 || dy != 0 || x != last_x || y != last_y) {
            accum_dx += dx;
            accum_dy += dy;
            pending_dx += dx;
            pending_dy += dy;
            startOrExtendMotion(timestamp);
        }
        last_x = x;
        last_y = y;
    }

    /**
     * SDL numbers buttons from one, LWJGL (and GLFW) start at zero.
     */
    private static int translateButton(int sdlButton) {
        return switch (sdlButton) {
            case SDL_BUTTON_LEFT -> 0;
            case SDL_BUTTON_RIGHT -> 1;
            case SDL_BUTTON_MIDDLE -> 2;
            default -> sdlButton - 1; // X1 = 3, X2 = 4, ...
        };
    }

    private void startOrExtendMotion(long timestamp) {
        if (!motion_pending) {
            motion_pending = true;
            pending_start_timestamp = timestamp;
        }
        pending_nanos = timestamp;
    }

    private void flushMotion() {
        if (!motion_pending) {
            return;
        }
        motion_pending = false;
        putEvent((byte) -1, (byte) 0, pending_dx, pending_dy, 0, pending_nanos);
        pending_dx = pending_dy = 0;
    }

    private void putMouseEvent(byte button, byte state, float dz, long nanos) {
        flushMotion(); // keep motion before the click or scroll that followed it
        putEvent(button, state, 0, 0, dz, nanos);
    }

    /**
     * Every event carries the cursor position and the motion since the previous event; Mouse
     * reports the motion while grabbed and the position otherwise. Layout: Mouse.EVENT_SIZE.
     */
    private void putEvent(byte button, byte state, float dx, float dy, float dz, long nanos) {
        tmp_event.clear();
        tmp_event.put(button).put(state)
            .putFloat(last_x).putFloat(last_y).putFloat(dx).putFloat(dy)
            .putFloat(dz).putLong(nanos);
        tmp_event.flip();
        event_queue.putEvent(tmp_event);
    }

    private void reset() {
        this.event_queue.clearEvents();
        accum_dx = accum_dy = 0;
        motion_pending = false;
        pending_dx = pending_dy = 0;
    }

    /**
     * Fills {@code coord_buffer} with the cursor position (x, y), the motion since the last poll
     * (dx, dy) and the wheel movement since the last poll, in LWJGL's float coordinates.
     */
    public void pollMouse(FloatBuffer coord_buffer, ByteBuffer buttons_buffer) {
        boolean pause = grabbed && Platform.get() == Platform.MACOSX
            && (SDL_GetModState() & SDL_KMOD_GUI) != 0;
        if (pause != grab_paused) {
            grab_paused = pause;
            LWJGLUtil.log(pause ? "Cmd held: mouse grab paused" : "Cmd released: mouse grab resumed");
            SDLUtil.warnIfFailed(SDL_SetWindowRelativeMouseMode(this.windowHandle, !pause),
                "enabled = " + !pause);
        }
        coord_buffer.put(0, last_x);
        coord_buffer.put(1, last_y);
        coord_buffer.put(2, accum_dx);
        coord_buffer.put(3, accum_dy);
        coord_buffer.put(4, accum_dz);
        accum_dx = accum_dy = 0;
        accum_dz = 0;
        for (int i = 0; i < button_states.length; i++)
            buttons_buffer.put(i, button_states[i]);
    }

    public void readMouse(ByteBuffer readBuffer) {
        flushMotion();
        event_queue.copyEvents(readBuffer);
    }

    public void setCursorPosition(int x, int y) {
        // The center of an LWJGL pixel (x,y) mapped back to the same integers.
        this.last_x = x + 0.5f;
        this.last_y = y + 0.5f;
        // Without focus the cursor is in use by another app. GLFW did not move it then either.
        if (SDL_GetKeyboardFocus() != this.windowHandle) {
            return;
        }
        // In relative mode SDL only records the position, and moves the cursor there
        // when relative mode ends (Mouse.setGrabbed relies on that when ungrabbing).
        SDL_WarpMouseInWindow(this.windowHandle, toSdlX(last_x), toSdlY(last_y));
    }

    public void grabMouse(boolean grab) {
        // Where relative mode is unsupported the cursor stays free, but motion events still
        // carry deltas, so grabbed mode keeps working; LWJGL2 never failed here.
        SDLUtil.warnIfFailed(SDL_SetWindowRelativeMouseMode(this.windowHandle, grab),
            "enabled = " + grab);
        this.grabbed = grab;
        this.grab_paused = false;
        this.reset();
    }

    public boolean hasWheel() {
        return true;
    }

    public int getButtonCount() {
        return BUTTON_COUNT;
    }

    public boolean isInsideWindow() {
        return SDL_GetMouseFocus() == this.windowHandle;
    }
}
