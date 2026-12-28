package com.thxc.recomp;

import android.content.ContentResolver;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.ImageDecoder;
import android.net.Uri;
import android.os.Build;
import android.util.AtomicFile;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;

final class LauncherWallpaper {
    private static final String FILE_NAME = "launcher-wallpaper.webp";
    private static final int MAX_DIMENSION = 2048;
    private static final int SAMPLE_DIMENSION = 48;
    private static final int HUE_BINS = 24;
    private static final double MIN_ACCENT_LUMINANCE = 0.25;

    private LauncherWallpaper() {}

    static Bitmap load(File directory, int sampleSize) {
        File image = new File(directory, FILE_NAME);
        if (!image.isFile()) return null;
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = sampleSize;
        return BitmapFactory.decodeFile(image.getPath(), options);
    }

    static synchronized Bitmap importImage(ContentResolver resolver, Uri source, File directory) throws IOException {
        Bitmap bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, source), (decoder, info, src) -> {
            decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
            int width = info.getSize().getWidth();
            int height = info.getSize().getHeight();
            int longestSide = Math.max(width, height);
            if (longestSide > MAX_DIMENSION) {
                double scale = (double) MAX_DIMENSION / longestSide;
                decoder.setTargetSize(Math.max(1, (int) Math.round(width * scale)),
                        Math.max(1, (int) Math.round(height * scale)));
            }
        });

        AtomicFile file = new AtomicFile(new File(directory, FILE_NAME));
        FileOutputStream output = file.startWrite();
        boolean written = false;
        try {
            Bitmap.CompressFormat format = Build.VERSION.SDK_INT >= 30
                    ? Bitmap.CompressFormat.WEBP_LOSSY : Bitmap.CompressFormat.WEBP;
            if (!bitmap.compress(format, 92, output)) throw new IOException("Cannot encode launcher wallpaper");
            file.finishWrite(output);
            written = true;
        } finally {
            if (!written) file.failWrite(output);
        }
        return bitmap;
    }

    static int accent(Bitmap wallpaper, int fallback) {
        float scale = Math.min(1f, (float) SAMPLE_DIMENSION / Math.max(wallpaper.getWidth(), wallpaper.getHeight()));
        int width = Math.max(1, Math.round(wallpaper.getWidth() * scale));
        int height = Math.max(1, Math.round(wallpaper.getHeight() * scale));
        Bitmap sample = Bitmap.createScaledBitmap(wallpaper, width, height, true);
        int[] pixels = new int[width * height];
        sample.getPixels(pixels, 0, width, 0, 0, width, height);
        if (sample != wallpaper) sample.recycle();

        double[] weights = new double[HUE_BINS];
        double[] red = new double[HUE_BINS], green = new double[HUE_BINS], blue = new double[HUE_BINS];
        double sumRed = 0, sumGreen = 0, sumBlue = 0;
        int visible = 0;
        float[] hsv = new float[3];
        for (int pixel : pixels) {
            if (Color.alpha(pixel) < 128) continue;
            int r = Color.red(pixel), g = Color.green(pixel), b = Color.blue(pixel);
            ++visible;
            sumRed += r;
            sumGreen += g;
            sumBlue += b;
            Color.colorToHSV(pixel, hsv);
            if (hsv[1] < .16f || hsv[2] < .12f) continue;
            int bin = Math.round(hsv[0] * HUE_BINS / 360f) % HUE_BINS;
            double weight = hsv[1] * (.45 + .55 * hsv[2]);
            weights[bin] += weight;
            red[bin] += r * weight;
            green[bin] += g * weight;
            blue[bin] += b * weight;
        }
        if (visible == 0) return fallback;

        // Include neighboring hues so a single color doesn't split at a bucket boundary.
        double best = 0;
        int chosen = Color.rgb((int) (sumRed / visible), (int) (sumGreen / visible), (int) (sumBlue / visible));
        for (int bin = 0; bin < HUE_BINS; ++bin) {
            int left = (bin + HUE_BINS - 1) % HUE_BINS, right = (bin + 1) % HUE_BINS;
            double weight = neighborhood(weights, bin, left, right);
            if (weight <= best || weight < visible * .06) continue;
            best = weight;
            chosen = Color.rgb(
                    (int) Math.round(neighborhood(red, bin, left, right) / weight),
                    (int) Math.round(neighborhood(green, bin, left, right) / weight),
                    (int) Math.round(neighborhood(blue, bin, left, right) / weight));
        }
        // The labels and icons drawn on a solid accent use dark ink.
        if (Color.luminance(chosen) >= MIN_ACCENT_LUMINANCE) return chosen;
        float low = 0, high = 1;
        for (int step = 0; step < 10; ++step) {
            float middle = (low + high) / 2;
            if (Color.luminance(mix(chosen, Color.WHITE, middle)) < MIN_ACCENT_LUMINANCE) low = middle;
            else high = middle;
        }
        return mix(chosen, Color.WHITE, high);
    }

    private static double neighborhood(double[] values, int center, int left, int right) {
        return values[center] + (values[left] + values[right]) * .5;
    }

    static int mix(int first, int second, float fraction) {
        return Color.rgb(
                Math.round(Color.red(first) + (Color.red(second) - Color.red(first)) * fraction),
                Math.round(Color.green(first) + (Color.green(second) - Color.green(first)) * fraction),
                Math.round(Color.blue(first) + (Color.blue(second) - Color.blue(first)) * fraction));
    }
}
