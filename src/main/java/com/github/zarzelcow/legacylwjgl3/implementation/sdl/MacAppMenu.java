/*
 * Copyright (c) 2026 Adventurecraft-Awakening
 * SPDX-License-Identifier: MIT
 *
 * This file alone is also available under the MIT License, see LICENSES/MIT.txt.
 * The project as a whole is under the LGPL 2.1, see LICENSE.
 */
package com.github.zarzelcow.legacylwjgl3.implementation.sdl;

import org.lwjgl.LWJGLUtil;
import org.lwjgl.system.Platform;
import org.lwjgl.system.macosx.ObjCRuntime;

import static org.lwjgl.system.JNI.*;
import static org.lwjgl.system.MemoryUtil.NULL;
import static org.lwjgl.system.macosx.ObjCRuntime.objc_getClass;
import static org.lwjgl.system.macosx.ObjCRuntime.sel_getUid;

/**
 * Adjusts the menu bar SDL builds on macOS when the app has none. SDL offers no hint or API
 * for it, so this goes through the Objective-C runtime.
 */
public final class MacAppMenu {
    private MacAppMenu() {
    }

    /**
     * Removes Cmd+W from SDL's Window > Close item. Holding W to walk and pressing Cmd sends W's
     * key repeats with Cmd held, so macOS picked the item and the game quit; GLFW's menu had no
     * Close item. The item and the window's close button still close the window. Call on the main
     * thread after SDL_Init(SDL_INIT_VIDEO), which builds the menu. Does nothing on other platforms.
     */
    public static void removeCloseShortcut() {
        if (Platform.get() != Platform.MACOSX) {
            return;
        }
        long msgSend = ObjCRuntime.getLibrary().getFunctionAddress("objc_msgSend");
        long app = invokePPP(objc_getClass("NSApplication"), sel_getUid("sharedApplication"), msgSend);
        long menu = invokePPP(app, sel_getUid("windowsMenu"), msgSend);
        // Found by action, not title, which is translated. SDL sets no target on its items.
        long index = menu == NULL ? -1 : invokePPPPP(menu, sel_getUid("indexOfItemWithTarget:andAction:"),
            NULL, sel_getUid("performClose:"), msgSend);
        if (index < 0) {
            // Expected when the menu is not SDL's (a nib, or one the app made): leave it as it is.
            LWJGLUtil.log("No Window > Close menu item; its Cmd+W shortcut is left as it is");
            return;
        }
        long item = invokePPJP(menu, sel_getUid("itemAtIndex:"), index, msgSend);
        long empty = invokePPP(objc_getClass("NSString"), sel_getUid("string"), msgSend);
        invokePPPV(item, sel_getUid("setKeyEquivalent:"), empty, msgSend);
    }
}
