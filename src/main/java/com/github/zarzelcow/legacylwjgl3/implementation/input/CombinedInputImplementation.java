package com.github.zarzelcow.legacylwjgl3.implementation.input;

import java.nio.ByteBuffer;
import java.nio.FloatBuffer;

import org.lwjgl.opengl.InputImplementation;
import org.lwjgl.sdl.SDL_Event;

/**
 * @author Zarzelcow
 * @created 28/09/2022 - 3:23 PM
 */
public class CombinedInputImplementation implements InputImplementation {
    private KeyboardImplementation keyboardImpl;
    private MouseImplementation mouseImpl;

    public CombinedInputImplementation(KeyboardImplementation keyboard, MouseImplementation mouse) {
        this.keyboardImpl = keyboard;
        this.mouseImpl = mouse;
    }

    // ~~~~~ KEYBOARD ~~~~~
    @Override
    public void createKeyboard() {
        keyboardImpl.createKeyboard();
    }

    @Override
    public void destroyKeyboard() {
        keyboardImpl.destroyKeyboard();
    }

    @Override
    public void pollKeyboard(ByteBuffer keyDownBuffer) {
        keyboardImpl.pollKeyboard(keyDownBuffer);
    }

    @Override
    public void readKeyboard(ByteBuffer readBuffer) {
        keyboardImpl.readKeyboard(readBuffer);
    }

    @Override
    public void handleKeyboardEvent(SDL_Event event) {
        keyboardImpl.handleKeyboardEvent(event);
    }

    @Override
    public void setTextInputActive(boolean active) {
        keyboardImpl.setTextInputActive(active);
    }

    @Override
    public boolean isTextInputActive() {
        return keyboardImpl.isTextInputActive();
    }

    @Override
    public void setTextInputArea(int x, int y, int width, int height, int cursor) {
        keyboardImpl.setTextInputArea(x, y, width, height, cursor);
    }

    // ~~~~~ MOUSE ~~~~~
    
    @Override
    public int getNativeCursorCapabilities() {
    	return 0;
    }

    @Override
    public void createMouse() {
        mouseImpl.createMouse();
    }

    @Override
    public void destroyMouse() {
        mouseImpl.destroyMouse();
    }

    @Override
    public void pollMouse(FloatBuffer coord_buffer, ByteBuffer buttons_buffer) {
        mouseImpl.pollMouse(coord_buffer, buttons_buffer);
    }

    @Override
    public void readMouse(ByteBuffer readBuffer) {
        mouseImpl.readMouse(readBuffer);
    }

    @Override
    public void setCursorPosition(int x, int y) {
        mouseImpl.setCursorPosition(x, y);
    }

    @Override
    public void grabMouse(boolean grab) {
        mouseImpl.grabMouse(grab);
    }

    @Override
    public boolean hasWheel() {
        return mouseImpl.hasWheel();
    }

    @Override
    public int getButtonCount() {
        return mouseImpl.getButtonCount();
    }

    @Override
    public boolean isInsideWindow() {
        return mouseImpl.isInsideWindow();
    }

    @Override
    public void handleMouseEvent(SDL_Event event) {
        mouseImpl.handleMouseEvent(event);
    }
}
