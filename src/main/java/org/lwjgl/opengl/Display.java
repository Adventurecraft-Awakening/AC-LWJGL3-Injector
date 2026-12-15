package org.lwjgl.opengl;

import java.nio.ByteBuffer;
import java.util.HashSet;

import com.github.zarzelcow.legacylwjgl3.implementation.LWJGLImplementationUtils;
import org.lwjgl.*;
//import org.lwjgl.input.Controllers;
import org.lwjgl.input.Keyboard;
import org.lwjgl.input.Mouse;
import org.lwjgl.sdl.*;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;

import static org.lwjgl.sdl.SDLError.*;
import static org.lwjgl.sdl.SDLSurface.*;
import static org.lwjgl.sdl.SDLVideo.*;

public class Display {

    private static final DisplayMode desktop_mode;

    private static String title = "Game";

    private static long windowHandle = MemoryUtil.NULL;

    private static long glContext = MemoryUtil.NULL;

    private static boolean resizable = false;

    private static boolean borderless_fullscreen = false;

    private static int swap_interval = 0;

    private static DisplayMode current_mode;

    private static int width = 0;

    private static int height = 0;

    private static int x = -1;

    private static int y = -1;

    private static boolean fullscreen;

    private static boolean window_resized = false;

    private static boolean close_requested = false;

    private static boolean window_created = false;

    private static boolean window_needs_recreate = false;

    private static ByteBuffer[] cached_icons = null;

    private Display() {
    }

    static {
        if (!SDLInit.SDL_Init(SDLInit.SDL_INIT_VIDEO)) {
            throw new ExceptionInInitializerError("Unable to initialize SDL: " + SDL_GetError());
        }

        // SDL owns the returned mode (SDL_DisplayMode const *): it must not be freed.
        SDL_DisplayMode mode = SDL_GetCurrentDisplayMode(SDL_GetPrimaryDisplay());
        desktop_mode = new DisplayMode(SDLUtil.throwIfNull(mode));
        current_mode = desktop_mode;
    }

    public static DisplayMode getDisplayMode() {
        return current_mode;
    }

    public static int setIcon(ByteBuffer[] icons) {
        if (cached_icons != icons) {
            cached_icons = new ByteBuffer[icons.length];
            for (int i = 0; i < icons.length; i++) {
                cached_icons[i] = BufferUtils.createByteBuffer(icons[i].capacity());
                int old_position = icons[i].position();
                cached_icons[i].put(icons[i]);
                icons[i].position(old_position);
                cached_icons[i].flip();
            }
        }

        if (isCreated()) {
            SDL_SetWindowIcon(windowHandle, iconsToSurface(cached_icons));
            return 1;
        } else {
            return 0;
        }
    }

    public static DisplayMode getDesktopDisplayMode() {
        return desktop_mode;
    }

    private static SDL_Surface iconsToSurface(ByteBuffer[] icons) {
        SDL_Surface primary = null;
        try {
            for (ByteBuffer icon : icons) {
                int size = icon.limit() / 4;
                int dimension = (int) Math.sqrt(size);
                SDL_Surface surface = SDLUtil.throwIfNull(SDL_CreateSurfaceFrom(
                    dimension, dimension, SDLPixels.SDL_PIXELFORMAT_RGBA32, icon, dimension * 4));

                if (primary == null) {
                    primary = surface;
                } else {
                    boolean ok = SDL_AddSurfaceAlternateImage(primary, surface);
                    SDL_DestroySurface(surface); // primary holds its own reference
                    if (!ok) {
                        SDLUtil.throwCurrent();
                    }
                }
            }
        } catch (Exception ex) {
            if (primary != null) {
                SDL_DestroySurface(primary);
            }
            throw ex;
        }
        return primary; // null if icons is empty
    }

    public static void update() throws LWJGLException {
        update(true);
    }

    public static void update(boolean processMessages) throws LWJGLException {
        if (window_needs_recreate) {
            destroyWindow();
            createWindow();
            window_needs_recreate = false;
        }

        window_resized = false;
        processEvents();
        if (processMessages) {
            if (Mouse.isCreated()) {
                Mouse.poll();
                //Mouse.updateCursor();
            }
            if (Keyboard.isCreated()) {
                Keyboard.poll();
            }
            //if (Controllers.isCreated()) {
            //	Controllers.poll();
            //}
        }
        swapBuffers();
    }

    public static boolean swapBuffers() {
        return SDL_GL_SwapWindow(windowHandle);
    }

    public static void create() throws LWJGLException {
        create(new PixelFormat());
    }

    public static void create(PixelFormat pixelFormat) throws LWJGLException {
        if (pixelFormat == null)
            throw new NullPointerException("pixelFormat must be not be null.");
        if (isCreated())
            throw new IllegalStateException("Only one LWJGL context may be instantiated at any one time.");

        // Hidden until createWindow() has configured it (GLFW_VISIBLE = false).
        long flags = SDL_WINDOW_OPENGL | SDL_WINDOW_HIDDEN;

        setGLAttribute(SDL_GL_ALPHA_SIZE, pixelFormat.getAlphaBits());
        setGLAttribute(SDL_GL_ACCUM_ALPHA_SIZE, pixelFormat.getAccumulationAlpha());

        setGLAttribute(SDL_GL_DEPTH_SIZE, pixelFormat.getDepthBits());
        setGLAttribute(SDL_GL_STENCIL_SIZE, pixelFormat.getStencilBits());

        // SDL needs the multisample buffer enabled explicitly; GLFW only had a sample count.
        setGLAttribute(SDL_GL_MULTISAMPLEBUFFERS, pixelFormat.getSamples() > 0 ? 1 : 0);
        setGLAttribute(SDL_GL_MULTISAMPLESAMPLES, pixelFormat.getSamples());
        setGLAttribute(SDL_GL_FRAMEBUFFER_SRGB_CAPABLE, pixelFormat.isSRGB() ? 1 : 0);
        setGLAttribute(SDL_GL_STEREO, pixelFormat.isStereo() ? 1 : 0);

        // GLFW_REFRESH_RATE has no equivalent here: SDL takes the refresh rate from
        // fullscreen mode (SDL_SetWindowFullscreenMode), which belongs in createWindow().

        windowHandle = SDL_CreateWindow(title, current_mode.getWidth(), current_mode.getHeight(), flags);
        if (windowHandle == MemoryUtil.NULL) {
            throw new LWJGLException("Display could not be created: " + SDL_GetError());
        }

        // Depending on the platform, the pixel format (depth bits, samples) is rejected here
        // instead of by SDL_CreateWindow. Fail the same way and clean up, like glfwCreateWindow
        // did: callers retry with a smaller format on LWJGLException.
        glContext = SDL_GL_CreateContext(windowHandle);
        if (glContext == MemoryUtil.NULL || !SDL_GL_MakeCurrent(windowHandle, glContext)) {
            String error = SDL_GetError();
            if (glContext != MemoryUtil.NULL) {
                check(SDL_GL_DestroyContext(glContext));
                glContext = MemoryUtil.NULL;
            }
            SDL_DestroyWindow(windowHandle);
            windowHandle = MemoryUtil.NULL;
            throw new LWJGLException("OpenGL context could not be created: " + error);
        }
        createWindow();
        GL.createCapabilities();
    }

    private static void check(boolean success) {
        if (!success) {
            SDLUtil.throwCurrent();
        }
    }

    private static void setGLAttribute(int attribute, int value) {
        check(SDL_GL_SetAttribute(attribute, value));
    }

    public static void setLocation(int new_x, int new_y) {
        x = new_x;
        y = new_y;

        if (isCreated() && !isFullscreen()) {
            check(SDL_SetWindowPosition(windowHandle, x, y));
        }
    }

    public static void setFullscreen(boolean fullscreen) throws LWJGLException {
        setDisplayModeAndFullscreenInternal(fullscreen, current_mode);
    }

    public static void setDisplayMode(DisplayMode mode) throws LWJGLException {
        setDisplayModeAndFullscreen(mode);
    }

    public static void setDisplayModeAndFullscreen(DisplayMode mode) throws LWJGLException {
        setDisplayModeAndFullscreenInternal(mode.isFullscreenCapable(), mode);
    }

    private static void setDisplayModeAndFullscreenInternal(boolean isFullscreen, DisplayMode mode) throws LWJGLException {
        if (mode == null)
            throw new NullPointerException("mode must be not be null.");

        DisplayMode old_mode = current_mode;
        current_mode = mode;
        boolean was_fullscreen = isFullscreen();
        fullscreen = isFullscreen;
        if (was_fullscreen != isFullscreen() || !mode.equals(old_mode)) {
            if (!isCreated())
                return;
            window_needs_recreate = true;
        }
    }

    private static void createWindow() throws LWJGLException {
        if (isCreated()) {
            return;
        }

        window_created = true;
        width = current_mode.getWidth();
        height = current_mode.getHeight();

        check(SDL_SetWindowResizable(windowHandle, resizable));

        if (isFullscreen() && !borderless_fullscreen) {
            // Exclusive fullscreen: ask SDL for the display mode closest to the requested one.
            try (MemoryStack stack = MemoryStack.stackPush()) {
                SDL_DisplayMode closest = SDL_DisplayMode.calloc(stack);
                check(SDL_GetClosestFullscreenDisplayMode(SDL_GetPrimaryDisplay(),
                    current_mode.getWidth(), current_mode.getHeight(), current_mode.getFrequency(), false, closest));
                check(SDL_SetWindowFullscreenMode(windowHandle, closest));
            }
            check(SDL_SetWindowFullscreen(windowHandle, true));
        } else {
            // Windowed, or "borderless fullscreen": an undecorated window of the mode's size.
            check(SDL_SetWindowFullscreen(windowHandle, false));
            check(SDL_SyncWindow(windowHandle)); // leaving fullscreen can be asynchronous
            check(SDL_SetWindowBordered(windowHandle, !isFullscreen()));
            check(SDL_SetWindowSize(windowHandle, current_mode.getWidth(), current_mode.getHeight()));
            check(SDL_SetWindowPosition(windowHandle, getWindowX(), getWindowY()));
        }

        // create general callbacks
        initControls();

        // set cached window icon if exists
        if (cached_icons != null) {
            setIcon(cached_icons);
        } else {
            setIcon(new ByteBuffer[]{LWJGLUtil.LWJGLIcon32x32, LWJGLUtil.LWJGLIcon16x16});
        }

        check(SDL_GL_SetSwapInterval(swap_interval));

        check(SDL_ShowWindow(windowHandle));
        check(SDL_RaiseWindow(windowHandle));

        window_needs_recreate = false;
    }

    static boolean getPrivilegedBoolean(final String property_name) {
        return Boolean.getBoolean(property_name);
    }

    private static void initControls() {
        if (getPrivilegedBoolean("org.lwjgl.opengl.Display.noinput")) {
            return;
        }

        if (!Mouse.isCreated() && !getPrivilegedBoolean("org.lwjgl.opengl.Display.nomouse")) {
            try {
                Mouse.create();
            } catch (LWJGLException e) {
                e.printStackTrace(System.err);
            }
        }
        if (!Keyboard.isCreated() && !getPrivilegedBoolean("org.lwjgl.opengl.Display.nokeyboard")) {
            try {
                Keyboard.create();
            } catch (LWJGLException e) {
                e.printStackTrace(System.err);
            }
        }
    }

    public static DisplayMode[] getAvailableDisplayModes() {
        int primaryMonitor = SDL_GetPrimaryDisplay();
        if (primaryMonitor == MemoryUtil.NULL) {
            return new DisplayMode[0];
        }
        var videoModes = SDL_GetFullscreenDisplayModes(primaryMonitor);
        if (videoModes == null) {
            return new DisplayMode[0];
        }
        try {
            var modes = new HashSet<DisplayMode>(videoModes.limit());
            for (int i = 0; i < videoModes.limit(); i++) {
                var mode = SDL_DisplayMode.create(videoModes.get(i));
                modes.add(new DisplayMode(mode));
            }
            return modes.toArray(new DisplayMode[0]);
        } finally {
            // The array and the modes it points to are one allocation, owned by the caller.
            SDLStdinc.SDL_free(videoModes);
        }
    }

    /**
     * Drains SDL's event queue and routes each event to the window, keyboard or mouse.
     * This replaces GLFW's callbacks, which fired inside glfwPollEvents. Every event is
     * taken off the queue, so types nobody handles cannot pile up in it.
     */
    private static void processEvents() {
        InputImplementation input = LWJGLImplementationUtils.getOrCreateInputImplementation();
        int windowId = SDL_GetWindowID(windowHandle);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            SDL_Event event = SDL_Event.malloc(stack);
            while (SDLEvents.SDL_PollEvent(event)) {
                int type = event.type();
                if (type >= SDLEvents.SDL_EVENT_WINDOW_FIRST && type <= SDLEvents.SDL_EVENT_WINDOW_LAST) {
                    SDL_WindowEvent windowEvent = event.window();
                    if (windowEvent.windowID() == windowId) {
                        handleWindowEvent(windowEvent);
                    }
                    continue;
                }
                if (Keyboard.isCreated()) {
                    input.handleKeyboardEvent(event);
                }
                if (Mouse.isCreated()) {
                    input.handleMouseEvent(event);
                }
            }
        }
    }

    private static void handleWindowEvent(SDL_WindowEvent event) {
        switch (event.type()) {
            case SDLEvents.SDL_EVENT_WINDOW_RESIZED -> resizeCallback(event.data1(), event.data2());
            case SDLEvents.SDL_EVENT_WINDOW_CLOSE_REQUESTED -> close_requested = true;
        }
    }

    private static void resizeCallback(int width, int height) {
        window_resized = true;
        Display.width = width;
        Display.height = height;
    }

    private static void destroyWindow() {
        if (!isCreated()) {
            return;
        }
        if (Mouse.isCreated()) {
            Mouse.destroy();
        }
        if (Keyboard.isCreated()) {
            Keyboard.destroy();
        }

        // TODO: glfwDestroyWindow?
        // Hide the window while maintaining it's context
        //GLFW.glfwHideWindow(handle);

        window_created = false;
    }

    public static void destroy() {
        destroyWindow();

        // SDL_Quit is not called: SDL_Init only runs in the static initializer,
        // so a later create() would have no video subsystem.
        if (glContext != MemoryUtil.NULL) {
            check(SDL_GL_DestroyContext(glContext));
            glContext = MemoryUtil.NULL;
        }
        if (windowHandle != MemoryUtil.NULL) {
            SDL_DestroyWindow(windowHandle);
            windowHandle = MemoryUtil.NULL;
        }
        close_requested = false;
    }

    public static boolean isCreated() {
        return window_created;
    }

    public static boolean isCloseRequested() {
        return close_requested;
    }

    public static boolean isActive() {
        return (SDL_GetWindowFlags(windowHandle) & SDL_WINDOW_MINIMIZED) == 0;
    }

    public static boolean isMaximized() {
        return (SDL_GetWindowFlags(windowHandle) & SDL_WINDOW_MAXIMIZED) != 0;
    }

    public static void setResizable(boolean isResizable) {
        resizable = isResizable;
        if (isCreated()) {
            check(SDL_SetWindowResizable(windowHandle, resizable));
        }
    }

    public static void setBorderlessFullscreen(boolean isBorderlessFullscreen) {
        borderless_fullscreen = isBorderlessFullscreen;
        window_needs_recreate = true;
    }

    public static void sync(int fps) {
        Sync.sync(fps);
    }

    public static String getTitle() {
        return title;
    }

    public static void setTitle(String newTitle) {
        if (newTitle == null) {
            newTitle = "";
        }
        title = newTitle;
        if (isCreated()) {
            check(SDL_SetWindowTitle(windowHandle, title));
        }
    }

    public static void setVSyncEnabled(boolean enabled) {
        setSwapInterval(enabled ? 1 : 0);
    }

    public static void setSwapInterval(int interval) {
        swap_interval = interval;
        if (isCreated()) {
            check(SDL_GL_SetSwapInterval(swap_interval));
        }
    }


    private static int getWindowX() {
        if (!isFullscreen()) {
            // if no display location set, center window
            if (x == -1) {
                return Math.max(0, (desktop_mode.getWidth() - current_mode.getWidth()) / 2);
            } else {
                return x;
            }
        } else {
            return 0;
        }
    }

    private static int getWindowY() {
        if (!isFullscreen()) {
            // if no display location set, center window
            if (y == -1) {
                return Math.max(0, (desktop_mode.getHeight() - current_mode.getHeight()) / 2);
            } else {
                return y;
            }
        } else {
            return 0;
        }
    }

    public static int getX() {
        if (isFullscreen()) {
            return 0;
        }
        return x;
    }

    public static int getY() {
        if (isFullscreen()) {
            return 0;
        }
        return y;
    }

    public static int getWidth() {
        return width;
    }

    public static int getHeight() {
        return height;
    }

    public static boolean isFullscreen() {
        return fullscreen;
    }

    public static boolean isBorderlessFullscreen() {
        return borderless_fullscreen;
    }

    public static int getSwapInterval() {
        return swap_interval;
    }

    public static boolean wasResized() {
        return window_resized;
    }

    public static long getHandle() {
        return windowHandle;
    }
}