package com.github.zarzelcow.legacylwjgl3.implementation;

import org.lwjgl.opengl.InputImplementation;

import com.github.zarzelcow.legacylwjgl3.implementation.input.CombinedInputImplementation;
import com.github.zarzelcow.legacylwjgl3.implementation.sdl.SDLKeyboardImplementation;
import com.github.zarzelcow.legacylwjgl3.implementation.sdl.SDLMouseImplementation;

/**
 * @author Zarzelcow
 * @created 28/09/2022 - 3:12 PM
 */
public class LWJGLImplementationUtils {
    private static InputImplementation _inputImplementation;

    public static InputImplementation getOrCreateInputImplementation() {
        if (_inputImplementation == null) {
            _inputImplementation = createImplementation();
        }
        return _inputImplementation;
    }

    private static InputImplementation createImplementation() {
        return new CombinedInputImplementation(new SDLKeyboardImplementation(), new SDLMouseImplementation());
    }

}
