/*
 * The choice of a pixel format is a port of GLFW 3.4 to Java (choosePixelFormatWGL in wgl_context.c
 * and _glfwChooseFBConfig in context.c), altered to work with windows of SDL. GLFW's license:
 *
 * Copyright (c) 2002-2006 Marcus Geelnard
 * Copyright (c) 2006-2019 Camilla Löwy <elmindreda@glfw.org>
 *
 * This software is provided 'as-is', without any express or implied
 * warranty. In no event will the authors be held liable for any damages
 * arising from the use of this software.
 *
 * Permission is granted to anyone to use this software for any purpose,
 * including commercial applications, and to alter it and redistribute it
 * freely, subject to the following restrictions:
 *
 * 1. The origin of this software must not be misrepresented; you must not
 *    claim that you wrote the original software. If you use this software
 *    in a product, an acknowledgment in the product documentation would
 *    be appreciated but is not required.
 *
 * 2. Altered source versions must be plainly marked as such, and must not
 *    be misrepresented as being the original software.
 *
 * 3. This notice may not be removed or altered from any source
 *    distribution.
 */
package com.github.zarzelcow.legacylwjgl3.implementation.sdl;

import org.lwjgl.LWJGLException;
import org.lwjgl.LWJGLUtil;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.PixelFormat;
import org.lwjgl.opengl.WGLCapabilities;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.system.windows.PIXELFORMATDESCRIPTOR;
import org.lwjgl.system.windows.User32;
import org.lwjgl.system.windows.WNDCLASSEX;
import org.lwjgl.system.windows.WindowsLibrary;

import java.lang.System.Logger;
import java.nio.IntBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

import static org.lwjgl.SDLUtil.require;
import static org.lwjgl.opengl.WGL.*;
import static org.lwjgl.opengl.WGLARBFramebufferSRGB.WGL_FRAMEBUFFER_SRGB_CAPABLE_ARB;
import static org.lwjgl.opengl.WGLARBMultisample.WGL_SAMPLES_ARB;
import static org.lwjgl.opengl.WGLARBPixelFormat.*;
import static org.lwjgl.sdl.SDLProperties.*;
import static org.lwjgl.sdl.SDLVideo.*;
import static org.lwjgl.system.MemoryUtil.NULL;
import static org.lwjgl.system.windows.GDI32.*;
import static org.lwjgl.system.windows.User32.*;

/**
 * Creates OpenGL windows on Windows with the pixel format that GLFW would choose: the closest one
 * that the graphics driver has.
 * <p>
 * SDL takes sizes as minimums instead. If no format of the driver has them, such as a depth of
 * 32 bits, it quietly takes one of Windows' software renderer ("GDI Generic", OpenGL 1.1).
 * No attribute or hint of SDL prevents that.
 */
public final class WglWindow {

    /** What to ask the driver for, in the order that {@link #listFormats} reads. Not every driver knows the last two. */
    private static final int[] ATTRIBUTES = {
        WGL_SUPPORT_OPENGL_ARB, WGL_DRAW_TO_WINDOW_ARB, WGL_DOUBLE_BUFFER_ARB, WGL_PIXEL_TYPE_ARB, WGL_ACCELERATION_ARB,
        WGL_RED_BITS_ARB, WGL_GREEN_BITS_ARB, WGL_BLUE_BITS_ARB, WGL_ALPHA_BITS_ARB,
        WGL_DEPTH_BITS_ARB, WGL_STENCIL_BITS_ARB, WGL_ACCUM_BITS_ARB, WGL_STEREO_ARB,
        WGL_SAMPLES_ARB, WGL_FRAMEBUFFER_SRGB_CAPABLE_ARB,
    };

    private WglWindow() {
    }

    /** Whether windows come from Win32, and not from another platform or video driver of SDL. */
    public static boolean isSupported() {
        return "windows".equals(SDL_GetCurrentVideoDriver());
    }

    /**
     * Like {@link org.lwjgl.sdl.SDLVideo#SDL_CreateWindow}, with {@code flags} that have
     * {@code SDL_WINDOW_OPENGL}, but ignores the attributes of SDL for the pixel format.
     *
     * @throws LWJGLException if the driver has no fitting format, or there is no driver
     */
    public static long create(String title, int width, int height, long flags, PixelFormat pixelFormat) throws LWJGLException {
        int props = SDL_CreateProperties();
        // A window gets its format only once, so the one of the probe can't be changed afterwards.
        // SDL copies the format of the carrier. Neither is made by SDL, as it only ever switches the IME
        // of the first window that it made, which has to be the one that stays.
        try (var probe = new HiddenWindow("WglProbe"); var carrier = new HiddenWindow("WglCarrier")) {
            carrier.setPixelFormat(choosePixelFormat(probe, pixelFormat));

            require(SDL_SetStringProperty(props, SDL_PROP_WINDOW_CREATE_TITLE_STRING, title)
                && SDL_SetNumberProperty(props, SDL_PROP_WINDOW_CREATE_WIDTH_NUMBER, width)
                && SDL_SetNumberProperty(props, SDL_PROP_WINDOW_CREATE_HEIGHT_NUMBER, height)
                && SDL_SetNumberProperty(props, SDL_PROP_WINDOW_CREATE_FLAGS_NUMBER, flags)
                && SDL_SetPointerProperty(props, SDL_PROP_WINDOW_CREATE_WIN32_PIXEL_FORMAT_HWND_POINTER, carrier.hwnd));
            long window = SDL_CreateWindowWithProperties(props);
            require(window != NULL);
            return window;
        } finally {
            SDL_DestroyProperties(props);
        }
    }

    private static int choosePixelFormat(HiddenWindow probe, PixelFormat pixelFormat) throws LWJGLException {
        long context = NULL;
        try (MemoryStack stack = MemoryStack.stackPush()) {
            // Any format of the driver will do: its functions are only there while one of its contexts is current.
            var error = stack.callocInt(1);
            var pfd = PIXELFORMATDESCRIPTOR.calloc(stack)
                .nSize((short) PIXELFORMATDESCRIPTOR.SIZEOF)
                .nVersion((short) 1)
                .dwFlags(PFD_DRAW_TO_WINDOW | PFD_SUPPORT_OPENGL | PFD_DOUBLEBUFFER)
                .iPixelType(PFD_TYPE_RGBA)
                .cColorBits((byte) 24);
            int index = ChoosePixelFormat(error, probe.hdc, pfd);
            requireWindows(index != 0, "choose a pixel format for the probe", error);
            probe.setPixelFormat(index);
            context = wglCreateContext(error, probe.hdc);
            requireWindows(context != NULL && wglMakeCurrent(error, probe.hdc, context), "create a probe context", error);

            var desired = new Format(0, 8, 8, 8,
                pixelFormat.getAlphaBits(), pixelFormat.getDepthBits(), pixelFormat.getStencilBits(),
                pixelFormat.getAccumulationAlpha(), pixelFormat.isStereo(), pixelFormat.getSamples(), pixelFormat.isSRGB());
            Format closest = chooseClosest(desired, listFormats(probe.hdc))
                .orElseThrow(() -> new LWJGLException("The graphics driver has no pixel format for " + desired));
            LWJGLUtil.LOGGER.log(Logger.Level.INFO, "Pixel format: " + closest);
            return closest.index;
        } finally {
            if (context != NULL) {
                wglMakeCurrent(null, probe.hdc, NULL);
                wglDeleteContext(null, context);
            }
        }
    }

    /** The formats that are drawn by a graphics driver, and work for a window with two buffers. */
    private static List<Format> listFormats(long hdc) throws LWJGLException {
        WGLCapabilities caps = GL.getCapabilitiesWGL();
        // Every driver since about 2000 has it, but Windows' software renderer doesn't.
        if (!caps.WGL_ARB_pixel_format) {
            throw new LWJGLException("Found no graphics driver that supports OpenGL");
        }

        // Asking for an attribute that the driver doesn't know is an error. Those stay 0.
        int known = ATTRIBUTES.length - 2;
        if (caps.WGL_ARB_multisample) {
            known++;
            // Only asked for along with samples, as it comes after them.
            if (caps.WGL_ARB_framebuffer_sRGB || caps.WGL_EXT_framebuffer_sRGB) {
                known++;
            }
        }
        int[] attributes = Arrays.copyOf(ATTRIBUTES, known);
        int[] v = new int[ATTRIBUTES.length];

        // In a VM of Parallels, the extension has fewer formats than DescribePixelFormat (from GLFW).
        getAttributes(hdc, 1, new int[]{WGL_NUMBER_PIXEL_FORMATS_ARB}, v);
        int count = Math.min(v[0], DescribePixelFormat(null, hdc, 1, null));

        var formats = new ArrayList<Format>();
        for (int index = 1; index <= count; index++) {
            getAttributes(hdc, index, attributes, v);
            if (v[0] != 0 && v[1] != 0 && v[2] != 0 && v[3] == WGL_TYPE_RGBA_ARB && v[4] != WGL_NO_ACCELERATION_ARB) {
                formats.add(new Format(index, v[5], v[6], v[7], v[8], v[9], v[10], v[11], v[12] != 0, v[13], v[14] != 0));
            }
        }
        return formats;
    }

    private static void getAttributes(long hdc, int index, int[] attributes, int[] values) throws LWJGLException {
        if (!wglGetPixelFormatAttribivARB(hdc, index, 0, attributes, values)) {
            throw new LWJGLException("Could not get the attributes of pixel format " + index);
        }
    }

    private static void requireWindows(boolean success, String action, IntBuffer error) throws LWJGLException {
        if (!success) {
            throw new LWJGLException("Could not " + action + ": Windows error " + error.get(0));
        }
    }

    /**
     * Stereo is required. Otherwise, the fewest missing buffers count first, then the closest colors,
     * and then the closest sizes of everything else. The first of equal formats wins.
     */
    static Optional<Format> chooseClosest(Format desired, List<Format> formats) {
        return formats.stream()
            .filter(format -> format.stereo || !desired.stereo)
            .min(Comparator.comparingInt(desired::countMissing)
                .thenComparingInt(desired::colorDiff)
                .thenComparingInt(desired::extraDiff));
    }

    /** Sizes are in bits. */
    record Format(
        int index, int red, int green, int blue, int alpha,
        int depth, int stencil, int accum, boolean stereo, int samples, boolean sRGB
    ) {
        int countMissing(Format other) {
            return (alpha > 0 && other.alpha == 0 ? 1 : 0)
                + (depth > 0 && other.depth == 0 ? 1 : 0)
                + (stencil > 0 && other.stencil == 0 ? 1 : 0)
                + (samples > 0 && other.samples == 0 ? 1 : 0);
        }

        int colorDiff(Format other) {
            return square(red - other.red) + square(green - other.green) + square(blue - other.blue);
        }

        int extraDiff(Format other) {
            return square(alpha - other.alpha) + square(depth - other.depth) + square(stencil - other.stencil)
                + square(accum - other.accum) + square(samples - other.samples) + (sRGB && !other.sRGB ? 1 : 0);
        }

        /** Makes many small differences matter less than a large one. */
        private static int square(int value) {
            return value * value;
        }
    }

    /** A window of Win32 that is never shown, with a class of its own as OpenGL has rules for those. */
    private static final class HiddenWindow implements AutoCloseable {

        private final String name;
        private long hwnd;
        private long hdc;

        HiddenWindow(String name) throws LWJGLException {
            this.name = name;
            try (MemoryStack stack = MemoryStack.stackPush()) {
                var error = stack.callocInt(1);
                var windowClass = WNDCLASSEX.calloc(stack)
                    .cbSize(WNDCLASSEX.SIZEOF)
                    .style(CS_OWNDC) // the window keeps its DC, which goes away along with it
                    .hInstance(WindowsLibrary.HINSTANCE)
                    .lpszClassName(stack.UTF16(name));
                MemoryUtil.memPutAddress(windowClass.address() + WNDCLASSEX.LPFNWNDPROC, User32.Functions.DefWindowProc);

                if (RegisterClassEx(error, windowClass) != 0) {
                    hwnd = CreateWindowEx(error, 0, name, "", WS_POPUP | WS_CLIPCHILDREN | WS_CLIPSIBLINGS,
                        0, 0, 1, 1, NULL, NULL, WindowsLibrary.HINSTANCE, NULL);
                }
                if (hwnd != NULL) {
                    hdc = GetDC(hwnd);
                }
                if (hdc == NULL) {
                    close();
                    requireWindows(false, "create the hidden window " + name, error);
                }
            }
        }

        void setPixelFormat(int index) throws LWJGLException {
            try (MemoryStack stack = MemoryStack.stackPush()) {
                var error = stack.callocInt(1);
                var pfd = PIXELFORMATDESCRIPTOR.calloc(stack);
                requireWindows(DescribePixelFormat(error, hdc, index, pfd) != 0 && SetPixelFormat(error, hdc, index, pfd),
                    "set pixel format " + index, error);
            }
        }

        @Override
        public void close() {
            if (hwnd != NULL) {
                DestroyWindow(null, hwnd);
            }
            UnregisterClass(null, name, WindowsLibrary.HINSTANCE); // fails harmlessly if it isn't registered
        }
    }
}
