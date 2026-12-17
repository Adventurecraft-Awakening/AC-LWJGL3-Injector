package org.lwjgl;

public class SDLException extends LWJGLException {

    public SDLException() {
        super();
    }

    public SDLException(String message) {
        super(message);
    }

    public SDLException(String message, Throwable cause) {
        super(message, cause);
    }

    public SDLException(Throwable cause) {
        super(cause);
    }
}
