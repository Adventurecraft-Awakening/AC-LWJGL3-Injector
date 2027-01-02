package org.lwjgl.opengl;

import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.util.HashSet;

import javax.annotation.Nullable;

import com.github.zarzelcow.legacylwjgl3.implementation.sdl.MacAppMenu;
import com.github.zarzelcow.legacylwjgl3.implementation.sdl.SDLInput;
import com.github.zarzelcow.legacylwjgl3.implementation.sdl.WglWindow;
import org.lwjgl.*;
//import org.lwjgl.input.Controllers;
import org.lwjgl.input.Keyboard;
import org.lwjgl.input.Mouse;
import org.lwjgl.sdl.*;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;

import static org.lwjgl.SDLUtil.require;
import static org.lwjgl.SDLUtil.warnIfFailed;
import static org.lwjgl.sdl.SDLError.*;
import static org.lwjgl.sdl.SDLSurface.*;
import static org.lwjgl.sdl.SDLVideo.*;

public class Display {

    /**
     * Gives the window a high-density framebuffer (Retina): sizes the game sees, from getWidth,
     * getHeight, display modes and Mouse, are then in pixels instead of points. LWJGL 2.9 had the
     * same property, but off by default, and reported points and left the scaling to the game.
     * On unless {@code -Dorg.lwjgl.opengl.Display.enableHighDPI=false}.
     */
    private static final boolean high_dpi =
        !"false".equalsIgnoreCase(System.getProperty("org.lwjgl.opengl.Display.enableHighDPI"));

    /** Pixels per point of the window, or of the primary display before there is one; 1 unless high_dpi. */
    private static float pixel_scale = 1;

    private static final DisplayMode desktop_mode;

    private static String title = "Game";

    private static long windowHandle = MemoryUtil.NULL;

    private static long glContext = MemoryUtil.NULL;

    private static boolean resizable = false;

    private static boolean borderless_fullscreen = false;

    private static int swap_interval = 0;

    /** Whether the last swapBuffers() failed. */
    private static boolean swap_failing = false;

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

    /** The settings of the last successful createWindow(), restored if a later change fails. */
    private static DisplayMode applied_mode;

    private static boolean applied_fullscreen;

    private static boolean applied_borderless_fullscreen;

    private Display() {
    }

    static {
        if (!SDLInit.SDL_Init(SDLInit.SDL_INIT_VIDEO)) {
            throw new ExceptionInInitializerError("Unable to initialize SDL: " + SDL_GetError());
        }
        MacAppMenu.removeCloseShortcut();

        // SDL owns the returned mode (SDL_DisplayMode const *): it must not be freed.
        SDL_DisplayMode mode = SDL_GetCurrentDisplayMode(SDL_GetPrimaryDisplay());
        try {
            desktop_mode = new DisplayMode(SDLUtil.throwIfNull(mode), high_dpi);
        } catch (SDLException e) {
            throw new RuntimeException(e);
        }
        current_mode = desktop_mode;
        pixel_scale = desktop_mode.getDensity();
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

        if (!isCreated() || cached_icons.length == 0) {
            return 0;
        }
        SDL_Surface surface = iconsToSurface(cached_icons);
        if (surface == null) {
            return 0;
        }
        try {
            // A missing icon does not stop the game (some Wayland compositors have no icon support).
            return warnIfFailed(SDL_SetWindowIcon(windowHandle, surface)) ? 1 : 0;
        } finally {
            SDL_DestroySurface(surface); // SDL_SetWindowIcon keeps its own copy
        }
    }

    public static DisplayMode getDesktopDisplayMode() {
        return desktop_mode;
    }

    /** One surface holding every icon size, or null (after logging why) if SDL fails. */
    private static @Nullable SDL_Surface iconsToSurface(ByteBuffer[] icons) {
        SDL_Surface primary = null;
        for (ByteBuffer icon : icons) {
            int size = icon.limit() / 4;
            int dimension = (int) Math.sqrt(size);
            SDL_Surface surface = SDL_CreateSurfaceFrom(
                dimension, dimension, SDLPixels.SDL_PIXELFORMAT_RGBA32, icon, dimension * 4);
            if (!warnIfFailed(surface != null)) {
                if (primary != null) {
                    SDL_DestroySurface(primary);
                }
                return null;
            }

            if (primary == null) {
                primary = surface;
            } else {
                boolean ok = SDL_AddSurfaceAlternateImage(primary, surface);
                SDL_DestroySurface(surface); // primary holds its own reference
                if (!warnIfFailed(ok)) {
                    SDL_DestroySurface(primary);
                    return null;
                }
            }
        }
        return primary;
    }

    public static void update() throws LWJGLException {
        update(true);
    }

    public static void update(boolean processMessages) throws LWJGLException {
        if (window_needs_recreate) {
            window_needs_recreate = false;
            reconfigureWindow();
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

    public static void swapBuffers() throws LWJGLException {
        // SwapBuffers can fail on Windows; LWJGL2 and GLFW ignored that and skipped the frame.
        boolean swapped = SDL_GL_SwapWindow(windowHandle);
        if (!swap_failing) {
            warnIfFailed(swapped); // only the first of a run of failures, not one per frame
        }
        swap_failing = !swapped;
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
        if (high_dpi) {
            flags |= SDL_WINDOW_HIGH_PIXEL_DENSITY;
        }

        // GLFW_REFRESH_RATE has no equivalent here: SDL takes the refresh rate from
        // fullscreen mode (SDL_SetWindowFullscreenMode), which belongs in createWindow().

        int pointWidth = current_mode.getPointWidth();
        int pointHeight = current_mode.getPointHeight();
        if (WglWindow.isSupported()) {
            windowHandle = WglWindow.create(title, pointWidth, pointHeight, flags, pixelFormat);
        } else {
            setPixelFormatAttributes(pixelFormat);
            windowHandle = SDL_CreateWindow(title, pointWidth, pointHeight, flags);
            if (windowHandle == MemoryUtil.NULL) {
                throw new LWJGLException("Display could not be created: " + SDL_GetError());
            }
        }

        // Depending on the platform, the pixel format (depth bits, samples) is rejected here
        // instead of by SDL_CreateWindow. Fail the same way and clean up, like glfwCreateWindow
        // did: callers retry with a smaller format on LWJGLException.
        glContext = SDL_GL_CreateContext(windowHandle);
        if (glContext == MemoryUtil.NULL || !SDL_GL_MakeCurrent(windowHandle, glContext)) {
            String error = SDL_GetError();
            if (glContext != MemoryUtil.NULL) {
                // Logged, not thrown: callers retry on the LWJGLException below.
                warnIfFailed(SDL_GL_DestroyContext(glContext));
                glContext = MemoryUtil.NULL;
            }
            SDL_DestroyWindow(windowHandle);
            windowHandle = MemoryUtil.NULL;
            throw new LWJGLException("OpenGL context could not be created: " + error);
        }
        try {
            createWindow();
        } catch (LWJGLException | RuntimeException e) {
            // Leave nothing behind, so that isCreated() is false and a retry can start over.
            destroy();
            throw e;
        }
        GL.createCapabilities();
    }

    private static void setPixelFormatAttributes(PixelFormat pixelFormat) throws LWJGLException {
        setGLAttribute(SDL_GL_ALPHA_SIZE, pixelFormat.getAlphaBits());
        setGLAttribute(SDL_GL_ACCUM_ALPHA_SIZE, pixelFormat.getAccumulationAlpha());

        setGLAttribute(SDL_GL_DEPTH_SIZE, pixelFormat.getDepthBits());
        setGLAttribute(SDL_GL_STENCIL_SIZE, pixelFormat.getStencilBits());

        // SDL needs the multisample buffer enabled explicitly; GLFW only had a sample count.
        setGLAttribute(SDL_GL_MULTISAMPLEBUFFERS, pixelFormat.getSamples() > 0 ? 1 : 0);
        setGLAttribute(SDL_GL_MULTISAMPLESAMPLES, pixelFormat.getSamples());
        setGLAttribute(SDL_GL_FRAMEBUFFER_SRGB_CAPABLE, pixelFormat.isSRGB() ? 1 : 0);
        setGLAttribute(SDL_GL_STEREO, pixelFormat.isStereo() ? 1 : 0);
    }

    private static void setGLAttribute(int attribute, int value) throws LWJGLException {
        require(SDL_GL_SetAttribute(attribute, value), "attribute " + attribute + " = " + value);
    }

    public static void setLocation(int new_x, int new_y) {
        x = new_x;
        y = new_y;

        if (isCreated() && !isFullscreen()) {
            // Wayland does not let windows position themselves.
            warnIfFailed(SDL_SetWindowPosition(windowHandle, x, y));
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

        warnIfFailed(SDL_SetWindowResizable(windowHandle, resizable));

        if (isFullscreen() && !borderless_fullscreen) {
            if (current_mode.equals(desktop_mode)) {
                // Desktop fullscreen: no mode switch, so the screen keeps its resolution and density.
                require(SDL_SetWindowFullscreenMode(windowHandle, null));
                // Without a mode, SDL fills the display the window is on. desktop_mode, which the
                // game takes its size from, describes the primary one.
                int primary = SDL_GetPrimaryDisplay();
                if (SDL_GetDisplayForWindow(windowHandle) != primary) {
                    int centered = SDL_WINDOWPOS_CENTERED_DISPLAY(primary);
                    // Wayland does not let windows position themselves.
                    warnIfFailed(SDL_SetWindowPosition(windowHandle, centered, centered));
                }
            } else {
                // Exclusive fullscreen at the mode closest to the requested one. SDL matches sizes
                // in points, and of two modes that match it picks the denser one, so those are left
                // out for a low-density mode. Without high_dpi a mode's density is not known.
                boolean include_high_density = !high_dpi || current_mode.getDensity() > 1;
                try (MemoryStack stack = MemoryStack.stackPush()) {
                    SDL_DisplayMode closest = SDL_DisplayMode.calloc(stack);
                    require(SDL_GetClosestFullscreenDisplayMode(SDL_GetPrimaryDisplay(),
                        current_mode.getPointWidth(), current_mode.getPointHeight(), current_mode.getFrequency(),
                        include_high_density, closest));
                    require(SDL_SetWindowFullscreenMode(windowHandle, closest));
                }
            }
            require(SDL_SetWindowFullscreen(windowHandle, true));
        } else {
            // Windowed, or "borderless fullscreen": an undecorated window of the mode's size.
            require(SDL_SetWindowFullscreen(windowHandle, false));
            // Leaving fullscreen can be asynchronous; SDL gives up waiting after a timeout,
            // without setting an error. The window still gets there, so that is not fatal.
            if (!SDL_SyncWindow(windowHandle)) {
                LWJGLUtil.LOGGER.log(System.Logger.Level.WARNING, "SDL_SyncWindow timed out");
            }
            warnIfFailed(SDL_SetWindowBordered(windowHandle, !isFullscreen()));
            warnIfFailed(SDL_SetWindowSize(windowHandle, current_mode.getPointWidth(), current_mode.getPointHeight()));
            // Wayland does not let windows position themselves.
            warnIfFailed(SDL_SetWindowPosition(windowHandle, getWindowX(), getWindowY()));
        }

        // set cached window icon if exists
        if (cached_icons != null) {
            setIcon(cached_icons);
        } else {
            setIcon(new ByteBuffer[]{LWJGLUtil.LWJGLIcon32x32, LWJGLUtil.LWJGLIcon16x16});
        }

        warnIfFailed(SDL_GL_SetSwapInterval(swap_interval), "interval " + swap_interval);

        // SDL goes fullscreen only once the window is shown, so its size is not known before.
        warnIfFailed(SDL_ShowWindow(windowHandle));
        warnIfFailed(SDL_RaiseWindow(windowHandle));

        if (high_dpi) {
            // The mode's size in pixels is only a guess (fullscreen can leave out a notch); ask SDL
            // once the window has its size. Later changes arrive as PIXEL_SIZE_CHANGED events.
            if (!SDL_SyncWindow(windowHandle)) {
                LWJGLUtil.LOGGER.log(System.Logger.Level.WARNING, "SDL_SyncWindow timed out");
            }
            updatePixelSize();
        }

        // create general callbacks
        initControls();

        window_needs_recreate = false;
        applied_mode = current_mode;
        applied_fullscreen = fullscreen;
        applied_borderless_fullscreen = borderless_fullscreen;
    }

    /**
     * Applies a mode, fullscreen or borderless change made while the window existed. LWJGL2
     * failed such a change synchronously and kept the old settings; here the change is applied
     * on the next update(), so on failure the last working settings are restored and the error
     * is thrown from update(). The failing change is not retried on the following frames.
     */
    private static void reconfigureWindow() throws LWJGLException {
        destroyWindow();
        try {
            createWindow();
        } catch (LWJGLException e) {
            destroyWindow();
            current_mode = applied_mode;
            fullscreen = applied_fullscreen;
            borderless_fullscreen = applied_borderless_fullscreen;
            try {
                createWindow();
            } catch (LWJGLException restoreError) {
                e.addSuppressed(restoreError);
            }
            throw e;
        }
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

    public static DisplayMode[] getAvailableDisplayModes() throws LWJGLException {
        int primaryMonitor = SDL_GetPrimaryDisplay();
        require(primaryMonitor != 0);
        var videoModes = SDL_GetFullscreenDisplayModes(primaryMonitor);
        require(videoModes != null);
        try {
            var modes = new HashSet<DisplayMode>(videoModes.limit());
            for (int i = 0; i < videoModes.limit(); i++) {
                var mode = SDL_DisplayMode.create(videoModes.get(i));
                modes.add(new DisplayMode(mode, high_dpi));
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
        int windowId = SDL_GetWindowID(windowHandle);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            SDL_Event event = SDL_Event.malloc(stack);
            while (SDLEvents.SDL_PollEvent(event)) {
                int type = event.type();
                if (type == SDLEvents.SDL_EVENT_QUIT) {
                    // macOS sends Quit (Cmd+Q, the app menu, logout/shutdown) only as this event.
                    close_requested = true;
                    continue;
                }
                if (type >= SDLEvents.SDL_EVENT_WINDOW_FIRST && type <= SDLEvents.SDL_EVENT_WINDOW_LAST) {
                    SDL_WindowEvent windowEvent = event.window();
                    if (windowEvent.windowID() == windowId) {
                        handleWindowEvent(windowEvent);
                    }
                    continue;
                }
                if (Keyboard.isCreated()) {
                    SDLInput.KEYBOARD.handleKeyboardEvent(event);
                }
                if (Mouse.isCreated()) {
                    SDLInput.MOUSE.handleMouseEvent(event);
                }
            }
        }
    }

    private static void handleWindowEvent(SDL_WindowEvent event) {
        switch (event.type()) {
            // RESIZED is in points, PIXEL_SIZE_CHANGED in pixels (also sent when the window moves
            // to a display of another density); report whichever matches getWidth/getHeight.
            case SDLEvents.SDL_EVENT_WINDOW_RESIZED -> {
                if (!high_dpi) {
                    resizeCallback(event.data1(), event.data2());
                }
            }
            case SDLEvents.SDL_EVENT_WINDOW_PIXEL_SIZE_CHANGED -> {
                if (high_dpi) {
                    updatePixelScale();
                    resizeCallback(event.data1(), event.data2());
                }
            }
            case SDLEvents.SDL_EVENT_WINDOW_FOCUS_LOST -> {
                if (Mouse.isCreated()) {
                    SDLInput.MOUSE.releaseAllButtons(event.timestamp());
                }
            }
            case SDLEvents.SDL_EVENT_WINDOW_CLOSE_REQUESTED -> close_requested = true;
        }
    }

    private static void updatePixelSize() {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            IntBuffer w = stack.mallocInt(1);
            IntBuffer h = stack.mallocInt(1);
            if (warnIfFailed(SDL_GetWindowSizeInPixels(windowHandle, w, h))) {
                width = w.get(0);
                height = h.get(0);
            }
        }
        updatePixelScale();
    }

    private static void updatePixelScale() {
        float scale = SDL_GetWindowPixelDensity(windowHandle);
        // SDL returns 0 on failure; keep the last known scale then.
        if (warnIfFailed(scale > 0)) {
            pixel_scale = scale;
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
            warnIfFailed(SDL_GL_DestroyContext(glContext));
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

    /**
     * Whether the window has keyboard focus, as in LWJGL 2. Minecraft opens its pause screen once this
     * has been false for half a second.
     */
    public static boolean isActive() {
        return (SDL_GetWindowFlags(windowHandle) & SDL_WINDOW_INPUT_FOCUS) != 0;
    }

    public static boolean isMaximized() {
        return (SDL_GetWindowFlags(windowHandle) & SDL_WINDOW_MAXIMIZED) != 0;
    }

    public static void setResizable(boolean isResizable) {
        resizable = isResizable;
        if (isCreated()) {
            warnIfFailed(SDL_SetWindowResizable(windowHandle, resizable));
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
            warnIfFailed(SDL_SetWindowTitle(windowHandle, title));
        }
    }

    public static void setVSyncEnabled(boolean enabled) {
        setSwapInterval(enabled ? 1 : 0);
    }

    public static void setSwapInterval(int interval) {
        swap_interval = interval;
        if (isCreated()) {
            // Not every driver supports every interval; LWJGL2 ignored that, so the game expects no error.
            warnIfFailed(SDL_GL_SetSwapInterval(swap_interval), "interval " + swap_interval);
        }
    }


    private static int getWindowX() {
        if (!isFullscreen()) {
            // if no display location set, center window
            if (x == -1) {
                return Math.max(0, (desktop_mode.getPointWidth() - current_mode.getPointWidth()) / 2);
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
                return Math.max(0, (desktop_mode.getPointHeight() - current_mode.getPointHeight()) / 2);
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

    /**
     * Pixels per point of the window: 2 on a typical Retina display when high DPI is on (see
     * {@code org.lwjgl.opengl.Display.enableHighDPI}), otherwise 1. getWidth, getHeight and Mouse
     * positions are already in pixels; this is for converting to the OS's point units, such as
     * sizing the first window. Before the window exists, this is the primary display's scale.
     */
    public static float getPixelScaleFactor() {
        return pixel_scale;
    }

    public static long getHandle() {
        return windowHandle;
    }
}