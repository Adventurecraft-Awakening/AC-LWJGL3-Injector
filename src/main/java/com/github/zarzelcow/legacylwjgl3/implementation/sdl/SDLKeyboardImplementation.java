package com.github.zarzelcow.legacylwjgl3.implementation.sdl;

import org.lwjgl.SDLUtil;
import org.lwjgl.input.Keyboard;
import org.lwjgl.input.Mouse;
import org.lwjgl.opengl.Display;
import org.lwjgl.opengl.EventQueue;
import org.lwjgl.sdl.SDL_Event;
import org.lwjgl.sdl.SDL_KeyboardEvent;
import org.lwjgl.sdl.SDL_Rect;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.Platform;

import java.nio.ByteBuffer;

import static com.github.zarzelcow.legacylwjgl3.implementation.sdl.SDLCoords.*;
import static org.lwjgl.sdl.SDLEvents.*;
import static org.lwjgl.sdl.SDLKeyboard.*;
import static org.lwjgl.sdl.SDLScancode.*;

public class SDLKeyboardImplementation {
    private long windowHandle;

    /**
     * Whether SDL text input is on; Keyboard decides, see Keyboard.setTextInputMode.
     */
    private boolean text_input;

    /**
     * Whether the last key press was an OS key repeat. SDL sends a repeated key's text right
     * after its key event but does not mark the text as repeated, so the text inherits this,
     * and Keyboard.enableRepeatEvents(false) filters repeated characters as in LWJGL2.
     */
    private boolean last_key_repeated;

    /**
     * In game (mouse grabbed) on macOS, Cmd is held: the keyboard belongs to a system shortcut, as if the
     * window had lost focus. A screenshot overlay such as Cmd+Shift+4's takes the keyboard without
     * taking focus, and the window gets the keys' releases only once it closes. See handleKeyEvent.
     */
    private boolean system_shortcut;

    private final byte[] key_down_buffer = new byte[Keyboard.KEYBOARD_SIZE];
    private final EventQueue event_queue = new EventQueue("Keyboard", Keyboard.EVENT_SIZE);

    private final ByteBuffer tmp_event = ByteBuffer.allocate(Keyboard.EVENT_SIZE);

    public void createKeyboard() {
        this.windowHandle = Display.getHandle();
        this.text_input = false;
    }

    public void destroyKeyboard() {
        if (this.text_input) {
            SDLUtil.warnIfFailed(SDL_StopTextInput(this.windowHandle));
            this.text_input = false;
        }
    }

    /**
     * SDL only sends SDL_EVENT_TEXT_INPUT (GLFW's char callback) while text input is on, and with
     * it on, holding a key brings up macOS's accent picker or an IME.
     */
    public void setTextInputActive(boolean active) {
        if (active == this.text_input) {
            return;
        }
        // Without text input keys still work, only typed characters are missing, so a failure
        // is not fatal. Record the state anyway, so a failure is logged once, not every poll.
        SDLUtil.warnIfFailed(active ? SDL_StartTextInput(this.windowHandle) : SDL_StopTextInput(this.windowHandle),
            active ? "start text input" : "stop text input");
        this.text_input = active;
    }

    public boolean isTextInputActive() {
        return this.text_input;
    }

    /**
     * Where text is being edited, for placing the IME's candidate window: a rectangle in LWJGL
     * pixel coordinates (origin at the bottom left, y up), and the cursor's x offset in it.
     */
    public void setTextInputArea(int x, int y, int width, int height, int cursor) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            SDL_Rect.Buffer rect = SDL_Rect.malloc(1, stack);
            // LWJGL y is the bottom edge, SDL y is the top edge.
            rect.get(0).set(
                Math.round(toSdlX(x)),
                Math.round(toSdlY(y + height)),
                Math.round(toSdlLength(width)),
                Math.round(toSdlLength(height)));
            int cursorInt = Math.round(toSdlLength(cursor));
            SDLUtil.warnIfFailed(SDL_SetTextInputArea(this.windowHandle, rect, cursorInt));
        }
    }

    /** Called by Display for every SDL event that is not a window event, while the keyboard is created. */
    public void handleKeyboardEvent(SDL_Event event) {
        switch (event.type()) {
            case SDL_EVENT_KEY_DOWN, SDL_EVENT_KEY_UP -> handleKeyEvent(event.key());
            case SDL_EVENT_TEXT_INPUT -> {
                ByteBuffer text = event.text().text();
                // SDL sets text on every SDL_EVENT_TEXT_INPUT; a null pointer would carry no characters.
                if (text == null) {
                    return;
                }
                long nanos = event.text().timestamp();
                while (text.hasRemaining()) {
                    int ch = readCodePoint(text);
                    // if the keycode is 0 minecraft instead uses the character code as the key pressed,
                    // not sure why but a keycode of -1 is used instead to fix this issue
                    putKeyboardEvent(-1, (byte) 1, ch, nanos, this.last_key_repeated);
                }
            }
            default -> {
            }
        }
    }

    /**
     * Like SDL on focus loss, Cmd pressed in game releases every held key: the Shift of Shift, Cmd,
     * 4, or a held W, whose real release the overlay would delay. Until Cmd is up, other presses
     * belong to the shortcut (the Shift of Cmd, Shift, 4) and are dropped. Releases of keys that
     * are not down, such as those delayed ones, are dropped too, so presses and releases pair up.
     */
    private void handleKeyEvent(SDL_KeyboardEvent keyEvent) {
        int key = translateScancode(keyEvent.scancode());
        boolean down = keyEvent.down();
        long nanos = keyEvent.timestamp();
        boolean command = Platform.get() == Platform.MACOSX
            && (key == Keyboard.KEY_LMETA || key == Keyboard.KEY_RMETA);
        if (command && down && !this.system_shortcut && Mouse.isGrabbed()) {
            this.system_shortcut = true;
            releaseAllKeys(nanos);
        }
        if (down ? this.system_shortcut && !command : this.key_down_buffer[key] == 0) {
            return;
        }
        // SDL still sees a key that Cmd released as down, so it comes back as a repeat, which the
        // game may ignore. It needs a new press, as SDL sends after focus loss.
        boolean repeat = keyEvent.repeat() && this.key_down_buffer[key] != 0;
        this.key_down_buffer[key] = down ? (byte) 1 : (byte) 0;
        this.last_key_repeated = down && repeat;
        putKeyboardEvent(key, this.key_down_buffer[key], 0, nanos, repeat);
        if (command && !down && this.key_down_buffer[Keyboard.KEY_LMETA] == 0
            && this.key_down_buffer[Keyboard.KEY_RMETA] == 0) {
            this.system_shortcut = false;
        }
    }

    private void releaseAllKeys(long nanos) {
        for (int key = 0; key < this.key_down_buffer.length; key++) {
            if (this.key_down_buffer[key] != 0) {
                this.key_down_buffer[key] = 0;
                putKeyboardEvent(key, (byte) 0, 0, nanos, false);
            }
        }
    }

    /**
     * Reads one UTF-8 code-point, advancing the buffer.
     *
     * @throws java.nio.BufferUnderflowException truncated sequence
     */
    private static int readCodePoint(ByteBuffer utf8) {
        int b0 = utf8.get() & 0xFF;
        return b0 < 0x80 ? b0 : readCodePointWide(utf8, b0);
    }

    private static int readCodePointWide(ByteBuffer utf8, int b0) {
        int point;
        int extra;
        if (b0 < 0xE0) {
            point = b0 & 0x1F;
            extra = 1;
        } else if (b0 < 0xF0) {
            point = b0 & 0x0F;
            extra = 2;
        } else {
            point = b0 & 0x07;
            extra = 3;
        }
        for (int k = 0; k < extra; k++) {
            point = (point << 6) | (utf8.get() & 0x3F);
        }
        return point;
    }

    private void putKeyboardEvent(int keycode, byte state, int ch, long nanos, boolean repeat) {
        this.tmp_event.clear();
        this.tmp_event.putInt(keycode).put(state).putInt(ch).putLong(nanos).put(repeat ? (byte) 1 : (byte) 0);
        this.tmp_event.flip();
        this.event_queue.putEvent(this.tmp_event);
    }

    public void pollKeyboard(ByteBuffer keyDownBuffer) {
        int old_position = keyDownBuffer.position();
        keyDownBuffer.put(this.key_down_buffer);
        keyDownBuffer.position(old_position);
    }

    public void readKeyboard(ByteBuffer readBuffer) {
        event_queue.copyEvents(readBuffer);
    }

    /**
     * Maps an SDL scancode (a physical key, like GLFW's key tokens) to an LWJGL key; unknown keys give KEY_NONE.
     */
    public static int translateScancode(int scancode) {
        if (scancode < 0 || scancode >= SDL2LWJGL.length) {
            return Keyboard.KEY_NONE;
        }
        return SDL2LWJGL[scancode];
    }

    private static final int[] SDL2LWJGL = new int[SDL_SCANCODE_COUNT];

    static {
        SDL2LWJGL[SDL_SCANCODE_UNKNOWN] = Keyboard.KEY_NONE;
        SDL2LWJGL[SDL_SCANCODE_SPACE] = Keyboard.KEY_SPACE;
        SDL2LWJGL[SDL_SCANCODE_APOSTROPHE] = Keyboard.KEY_APOSTROPHE;
        SDL2LWJGL[SDL_SCANCODE_COMMA] = Keyboard.KEY_COMMA;
        SDL2LWJGL[SDL_SCANCODE_MINUS] = Keyboard.KEY_MINUS;
        SDL2LWJGL[SDL_SCANCODE_PERIOD] = Keyboard.KEY_PERIOD;
        SDL2LWJGL[SDL_SCANCODE_SLASH] = Keyboard.KEY_SLASH;
        SDL2LWJGL[SDL_SCANCODE_0] = Keyboard.KEY_0;
        SDL2LWJGL[SDL_SCANCODE_1] = Keyboard.KEY_1;
        SDL2LWJGL[SDL_SCANCODE_2] = Keyboard.KEY_2;
        SDL2LWJGL[SDL_SCANCODE_3] = Keyboard.KEY_3;
        SDL2LWJGL[SDL_SCANCODE_4] = Keyboard.KEY_4;
        SDL2LWJGL[SDL_SCANCODE_5] = Keyboard.KEY_5;
        SDL2LWJGL[SDL_SCANCODE_6] = Keyboard.KEY_6;
        SDL2LWJGL[SDL_SCANCODE_7] = Keyboard.KEY_7;
        SDL2LWJGL[SDL_SCANCODE_8] = Keyboard.KEY_8;
        SDL2LWJGL[SDL_SCANCODE_9] = Keyboard.KEY_9;
        SDL2LWJGL[SDL_SCANCODE_SEMICOLON] = Keyboard.KEY_SEMICOLON;
        SDL2LWJGL[SDL_SCANCODE_EQUALS] = Keyboard.KEY_EQUALS;
        SDL2LWJGL[SDL_SCANCODE_A] = Keyboard.KEY_A;
        SDL2LWJGL[SDL_SCANCODE_B] = Keyboard.KEY_B;
        SDL2LWJGL[SDL_SCANCODE_C] = Keyboard.KEY_C;
        SDL2LWJGL[SDL_SCANCODE_D] = Keyboard.KEY_D;
        SDL2LWJGL[SDL_SCANCODE_E] = Keyboard.KEY_E;
        SDL2LWJGL[SDL_SCANCODE_F] = Keyboard.KEY_F;
        SDL2LWJGL[SDL_SCANCODE_G] = Keyboard.KEY_G;
        SDL2LWJGL[SDL_SCANCODE_H] = Keyboard.KEY_H;
        SDL2LWJGL[SDL_SCANCODE_I] = Keyboard.KEY_I;
        SDL2LWJGL[SDL_SCANCODE_J] = Keyboard.KEY_J;
        SDL2LWJGL[SDL_SCANCODE_K] = Keyboard.KEY_K;
        SDL2LWJGL[SDL_SCANCODE_L] = Keyboard.KEY_L;
        SDL2LWJGL[SDL_SCANCODE_M] = Keyboard.KEY_M;
        SDL2LWJGL[SDL_SCANCODE_N] = Keyboard.KEY_N;
        SDL2LWJGL[SDL_SCANCODE_O] = Keyboard.KEY_O;
        SDL2LWJGL[SDL_SCANCODE_P] = Keyboard.KEY_P;
        SDL2LWJGL[SDL_SCANCODE_Q] = Keyboard.KEY_Q;
        SDL2LWJGL[SDL_SCANCODE_R] = Keyboard.KEY_R;
        SDL2LWJGL[SDL_SCANCODE_S] = Keyboard.KEY_S;
        SDL2LWJGL[SDL_SCANCODE_T] = Keyboard.KEY_T;
        SDL2LWJGL[SDL_SCANCODE_U] = Keyboard.KEY_U;
        SDL2LWJGL[SDL_SCANCODE_V] = Keyboard.KEY_V;
        SDL2LWJGL[SDL_SCANCODE_W] = Keyboard.KEY_W;
        SDL2LWJGL[SDL_SCANCODE_X] = Keyboard.KEY_X;
        SDL2LWJGL[SDL_SCANCODE_Y] = Keyboard.KEY_Y;
        SDL2LWJGL[SDL_SCANCODE_Z] = Keyboard.KEY_Z;
        SDL2LWJGL[SDL_SCANCODE_LEFTBRACKET] = Keyboard.KEY_LBRACKET;
        SDL2LWJGL[SDL_SCANCODE_BACKSLASH] = Keyboard.KEY_BACKSLASH;
        SDL2LWJGL[SDL_SCANCODE_RIGHTBRACKET] = Keyboard.KEY_RBRACKET;
        SDL2LWJGL[SDL_SCANCODE_GRAVE] = Keyboard.KEY_GRAVE;
        // GLFW's "non-US #1/#2"; GLFW itself assigns these inconsistently between platforms.
        SDL2LWJGL[SDL_SCANCODE_NONUSBACKSLASH] = Keyboard.KEY_WORLD_1;
        SDL2LWJGL[SDL_SCANCODE_NONUSHASH] = Keyboard.KEY_WORLD_2;
        SDL2LWJGL[SDL_SCANCODE_ESCAPE] = Keyboard.KEY_ESCAPE;
        SDL2LWJGL[SDL_SCANCODE_RETURN] = Keyboard.KEY_RETURN;
        SDL2LWJGL[SDL_SCANCODE_TAB] = Keyboard.KEY_TAB;
        SDL2LWJGL[SDL_SCANCODE_BACKSPACE] = Keyboard.KEY_BACK;
        SDL2LWJGL[SDL_SCANCODE_INSERT] = Keyboard.KEY_INSERT;
        SDL2LWJGL[SDL_SCANCODE_DELETE] = Keyboard.KEY_DELETE;
        SDL2LWJGL[SDL_SCANCODE_RIGHT] = Keyboard.KEY_RIGHT;
        SDL2LWJGL[SDL_SCANCODE_LEFT] = Keyboard.KEY_LEFT;
        SDL2LWJGL[SDL_SCANCODE_DOWN] = Keyboard.KEY_DOWN;
        SDL2LWJGL[SDL_SCANCODE_UP] = Keyboard.KEY_UP;
        SDL2LWJGL[SDL_SCANCODE_PAGEUP] = Keyboard.KEY_PRIOR;
        SDL2LWJGL[SDL_SCANCODE_PAGEDOWN] = Keyboard.KEY_NEXT;
        SDL2LWJGL[SDL_SCANCODE_HOME] = Keyboard.KEY_HOME;
        SDL2LWJGL[SDL_SCANCODE_END] = Keyboard.KEY_END;
        SDL2LWJGL[SDL_SCANCODE_CAPSLOCK] = Keyboard.KEY_CAPITAL;
        SDL2LWJGL[SDL_SCANCODE_SCROLLLOCK] = Keyboard.KEY_SCROLL;
        SDL2LWJGL[SDL_SCANCODE_NUMLOCKCLEAR] = Keyboard.KEY_NUMLOCK;
        SDL2LWJGL[SDL_SCANCODE_PRINTSCREEN] = Keyboard.KEY_PRINT_SCREEN;
        SDL2LWJGL[SDL_SCANCODE_PAUSE] = Keyboard.KEY_PAUSE;
        SDL2LWJGL[SDL_SCANCODE_F1] = Keyboard.KEY_F1;
        SDL2LWJGL[SDL_SCANCODE_F2] = Keyboard.KEY_F2;
        SDL2LWJGL[SDL_SCANCODE_F3] = Keyboard.KEY_F3;
        SDL2LWJGL[SDL_SCANCODE_F4] = Keyboard.KEY_F4;
        SDL2LWJGL[SDL_SCANCODE_F5] = Keyboard.KEY_F5;
        SDL2LWJGL[SDL_SCANCODE_F6] = Keyboard.KEY_F6;
        SDL2LWJGL[SDL_SCANCODE_F7] = Keyboard.KEY_F7;
        SDL2LWJGL[SDL_SCANCODE_F8] = Keyboard.KEY_F8;
        SDL2LWJGL[SDL_SCANCODE_F9] = Keyboard.KEY_F9;
        SDL2LWJGL[SDL_SCANCODE_F10] = Keyboard.KEY_F10;
        SDL2LWJGL[SDL_SCANCODE_F11] = Keyboard.KEY_F11;
        SDL2LWJGL[SDL_SCANCODE_F12] = Keyboard.KEY_F12;
        SDL2LWJGL[SDL_SCANCODE_F13] = Keyboard.KEY_F13;
        SDL2LWJGL[SDL_SCANCODE_F14] = Keyboard.KEY_F14;
        SDL2LWJGL[SDL_SCANCODE_F15] = Keyboard.KEY_F15;
        SDL2LWJGL[SDL_SCANCODE_F16] = Keyboard.KEY_F16;
        SDL2LWJGL[SDL_SCANCODE_F17] = Keyboard.KEY_F17;
        SDL2LWJGL[SDL_SCANCODE_F18] = Keyboard.KEY_F18;
        SDL2LWJGL[SDL_SCANCODE_F19] = Keyboard.KEY_F19;
        SDL2LWJGL[SDL_SCANCODE_F20] = Keyboard.KEY_F20;
        SDL2LWJGL[SDL_SCANCODE_F21] = Keyboard.KEY_F21;
        SDL2LWJGL[SDL_SCANCODE_F22] = Keyboard.KEY_F22;
        SDL2LWJGL[SDL_SCANCODE_F23] = Keyboard.KEY_F23;
        SDL2LWJGL[SDL_SCANCODE_F24] = Keyboard.KEY_F24;
        // SDL has no F25 scancode, so Keyboard.KEY_F25 is never reported.
        SDL2LWJGL[SDL_SCANCODE_KP_0] = Keyboard.KEY_NUMPAD0;
        SDL2LWJGL[SDL_SCANCODE_KP_1] = Keyboard.KEY_NUMPAD1;
        SDL2LWJGL[SDL_SCANCODE_KP_2] = Keyboard.KEY_NUMPAD2;
        SDL2LWJGL[SDL_SCANCODE_KP_3] = Keyboard.KEY_NUMPAD3;
        SDL2LWJGL[SDL_SCANCODE_KP_4] = Keyboard.KEY_NUMPAD4;
        SDL2LWJGL[SDL_SCANCODE_KP_5] = Keyboard.KEY_NUMPAD5;
        SDL2LWJGL[SDL_SCANCODE_KP_6] = Keyboard.KEY_NUMPAD6;
        SDL2LWJGL[SDL_SCANCODE_KP_7] = Keyboard.KEY_NUMPAD7;
        SDL2LWJGL[SDL_SCANCODE_KP_8] = Keyboard.KEY_NUMPAD8;
        SDL2LWJGL[SDL_SCANCODE_KP_9] = Keyboard.KEY_NUMPAD9;
        SDL2LWJGL[SDL_SCANCODE_KP_PERIOD] = Keyboard.KEY_DECIMAL;
        SDL2LWJGL[SDL_SCANCODE_KP_DIVIDE] = Keyboard.KEY_DIVIDE;
        SDL2LWJGL[SDL_SCANCODE_KP_MULTIPLY] = Keyboard.KEY_MULTIPLY;
        SDL2LWJGL[SDL_SCANCODE_KP_MINUS] = Keyboard.KEY_SUBTRACT;
        SDL2LWJGL[SDL_SCANCODE_KP_PLUS] = Keyboard.KEY_ADD;
        SDL2LWJGL[SDL_SCANCODE_KP_ENTER] = Keyboard.KEY_NUMPADENTER;
        SDL2LWJGL[SDL_SCANCODE_KP_EQUALS] = Keyboard.KEY_NUMPADEQUALS;
        SDL2LWJGL[SDL_SCANCODE_LSHIFT] = Keyboard.KEY_LSHIFT;
        SDL2LWJGL[SDL_SCANCODE_LCTRL] = Keyboard.KEY_LCONTROL;
        SDL2LWJGL[SDL_SCANCODE_LALT] = Keyboard.KEY_LMENU;
        SDL2LWJGL[SDL_SCANCODE_LGUI] = Keyboard.KEY_LMETA;
        SDL2LWJGL[SDL_SCANCODE_RSHIFT] = Keyboard.KEY_RSHIFT;
        SDL2LWJGL[SDL_SCANCODE_RCTRL] = Keyboard.KEY_RCONTROL;
        SDL2LWJGL[SDL_SCANCODE_RALT] = Keyboard.KEY_RMENU;
        SDL2LWJGL[SDL_SCANCODE_RGUI] = Keyboard.KEY_RMETA;
        // The context-menu key: SDL reports it as APPLICATION on PC keyboards, MENU elsewhere.
        SDL2LWJGL[SDL_SCANCODE_APPLICATION] = Keyboard.KEY_MENU;
        SDL2LWJGL[SDL_SCANCODE_MENU] = Keyboard.KEY_MENU;
    }
}
