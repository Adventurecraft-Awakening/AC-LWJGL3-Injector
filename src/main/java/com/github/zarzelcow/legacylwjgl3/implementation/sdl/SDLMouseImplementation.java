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
    /**
     * The count the GLFW backend reported (GLFW_MOUSE_BUTTON_LAST + 1).
     */
    private static final int BUTTON_COUNT = 8;

    /**
     * Longest span of motion merged into one event, using event timestamps.
     */
    private static final long MAX_MERGE_NANOS = 50_000;

    private long windowHandle;
    private boolean grabbed;

    private final EventQueue event_queue = new EventQueue("Mouse", Mouse.EVENT_SIZE);

    private final ByteBuffer tmp_event = ByteBuffer.allocate(Mouse.EVENT_SIZE);

    private int last_x;
    private int last_y;
    private int accum_dx;
    private int accum_dy;
    private int accum_dz;
    /**
     * Sub-pixel remainder of SDL's relative motion, carried into the next event.
     */
    private float rel_x;
    private float rel_y;
    private final byte[] button_states = new byte[BUTTON_COUNT];

    /**
     * Motion not queued yet. A high-poll-rate mouse sends thousands of motion events a second,
     * which would overflow the event queue and push out clicks; motion is merged into one event
     * instead, queued before the next button or wheel event or when the game reads events.
     */
    private boolean motion_pending;
    /**
     * Grabbed: motion summed since the last queued event. Not grabbed, last_x/last_y is used.
     */
    private int pending_dx;
    private int pending_dy;
    private long pending_nanos;
    /**
     * SDL timestamp of the first motion in the pending event.
     */
    private long pending_start_timestamp;

    @Override
    public void createMouse() {
        this.windowHandle = Display.getHandle();

        // SDL's relative mode (used while grabbed) reads raw, unaccelerated motion where the
        // platform offers it. This hint applies the OS pointer settings instead.
        if (Mouse.getPrivilegedBoolean("org.lwjgl.input.Mouse.disableRawInput")) {
            SDLUtil.warnIfFailed(SDL_SetHint(SDL_HINT_MOUSE_RELATIVE_SYSTEM_SCALE, "1"),
                SDL_HINT_MOUSE_RELATIVE_SYSTEM_SCALE);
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
        // Timestamp says when the motion happened.
        long timestamp = motion.timestamp();
        if (motion_pending && timestamp - pending_start_timestamp >= MAX_MERGE_NANOS) {
            flushMotion();
        }
        // LWJGL y-axis points up, SDL down.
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
                pending_dx += dx;
                pending_dy += dy;
                startOrExtendMotion(timestamp, nanos);
            }
        } else if (x != last_x || y != last_y) {
            startOrExtendMotion(timestamp, nanos);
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

    private void startOrExtendMotion(long timestamp, long nanos) {
        if (!motion_pending) {
            motion_pending = true;
            pending_start_timestamp = timestamp;
        }
        pending_nanos = nanos;
    }

    private void flushMotion() {
        if (!motion_pending) {
            return;
        }
        motion_pending = false;
        if (grabbed) {
            putMouseEventWithCoords((byte) -1, (byte) 0, pending_dx, pending_dy, 0, pending_nanos);
            pending_dx = pending_dy = 0;
        } else {
            putMouseEventWithCoords((byte) -1, (byte) 0, last_x, last_y, 0, pending_nanos);
        }
    }

    private void putMouseEvent(byte button, byte state, int dz, long nanos) {
        flushMotion(); // keep motion before the click or scroll that followed it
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
        motion_pending = false;
        pending_dx = pending_dy = 0;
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
        flushMotion();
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
            "enabled = " + grab);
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
