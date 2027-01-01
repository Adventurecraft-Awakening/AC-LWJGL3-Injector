/*
 * Copyright (c) 2025-2026 Adventurecraft-Awakening
 * SPDX-License-Identifier: MIT
 *
 * This file alone is also available under the MIT License, see LICENSES/MIT.txt.
 * The project as a whole is under the LGPL 2.1, see LICENSE.
 */
package org.lwjgl.util;

import com.sun.management.HotSpotDiagnosticMXBean;

import java.lang.management.ManagementFactory;

public final class FastMath {

    public static final boolean USE_FMA = detectFma();

    public static float clamp(float value, float min, float max) {
        return Math.min(max, Math.max(value, min));
    }

    public static double clamp(double value, double min, double max) {
        return Math.min(max, Math.max(value, min));
    }

    public static float mulAdd(float a, float b, float c) {
        if (USE_FMA) {
            return Math.fma(a, b, c);
        } else {
            return a * b + c;
        }
    }

    public static double mulAdd(double a, double b, double c) {
        if (USE_FMA) {
            return Math.fma(a, b, c);
        } else {
            return a * b + c;
        }
    }

    public static float mulSub(float a, float b, float c) {
        if (USE_FMA) {
            return Math.fma(a, b, -c);
        } else {
            return a * b - c;
        }
    }

    public static double mulSub(double a, double b, double c) {
        if (USE_FMA) {
            return Math.fma(a, b, -c);
        } else {
            return a * b - c;
        }
    }

    public static float negMulAdd(float a, float b, float c) {
        if (USE_FMA) {
            return Math.fma(-a, b, c);
        } else {
            return -(a * b) + c;
        }
    }

    public static double negMulAdd(double a, double b, double c) {
        if (USE_FMA) {
            return Math.fma(-a, b, c);
        } else {
            return -(a * b) + c;
        }
    }

    public static float negMulSub(float a, float b, float c) {
        if (USE_FMA) {
            return Math.fma(-a, b, -c);
        } else {
            return -(a * b) - c;
        }
    }

    public static double negMulSub(double a, double b, double c) {
        if (USE_FMA) {
            return Math.fma(-a, b, -c);
        } else {
            return -(a * b) - c;
        }
    }

    private static boolean detectFma() {
        Boolean flag = readUseFmaFlag();
        if (flag != null) {
            return flag;
        }
        // FMA is part of the base AArch64 floating-point instruction set.
        if ("aarch64".equals(System.getProperty("os.arch"))) {
            return true;
        }
        return benchFmaAndScalar();
    }

    private static Boolean readUseFmaFlag() {
        try {
            var bean = ManagementFactory.getPlatformMXBean(HotSpotDiagnosticMXBean.class);
            return Boolean.parseBoolean(bean.getVMOption("UseFMA").getValue());
        } catch (IllegalArgumentException | LinkageError | SecurityException e) {
            // Expected on non-HotSpot VMs, or runtimes without `jdk.management`.
            return null;
        }
    }

    /**
     * Detect software fallback of `Math.fma` by timing against a dependent mul-add:
     * Hardware FMA costs about a mul-add, so only a large slowdown counts.
     * The fastest of several runs filters out noise.
     */
    private static boolean benchFmaAndScalar() {
        final int chainLength = 4096;
        long fmaMin = Long.MAX_VALUE;
        long scalarMin = Long.MAX_VALUE;
        for (int j = 0; j < 64; j++) {
            long start = System.nanoTime();
            float fmaResult = chainFma(1.0f + j, chainLength);
            fmaMin = Math.min(fmaMin, System.nanoTime() - start);

            start = System.nanoTime();
            float mulAddResult = chainMulAdd(1.0f + j, chainLength);
            scalarMin = Math.min(scalarMin, System.nanoTime() - start);

            // Reading the results keeps the chains alive;
            // a wrong result means `Math.fma` can't be trusted.
            if (fmaResult != 2.0f || mulAddResult != 2.0f) {
                return false;
            }
        }
        // Hardware FMA is ~1.1x the cost of mul-add even when interpreted;
        // software fallback is >30x slower in every tier.
        return fmaMin < 2 * scalarMin;
    }

    // x converges to 2 and stays finite, to avoid a
    // fast-path for infinities in software fallback.
    private static float chainFma(float x, int n) {
        for (int i = 0; i < n; i++) {
            x = Math.fma(x, 0.5f, 1.0f);
        }
        return x;
    }

    private static float chainMulAdd(float x, int n) {
        for (int i = 0; i < n; i++) {
            x = x * 0.5f + 1.0f;
        }
        return x;
    }
}
