package com.firesahc.xposed.godmodepro.preview;

import android.graphics.Bitmap;

/** Pixel ownership and placement travel together from capture to transfer. */
public record CapturedPreview(Bitmap image, PreviewRegion region) {}
