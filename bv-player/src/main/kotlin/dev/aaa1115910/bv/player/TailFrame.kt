package dev.aaa1115910.bv.player

import android.graphics.Bitmap

// A few bright logos or subtitles on a black screen should not replace the last picture.
internal inline fun hasPicture(pixel: (x: Int, y: Int) -> Int): Boolean {
    var visible = 0
    for (y in 0 until 9) for (x in 0 until 16) {
        val color = pixel(x, y)
        val luma = (color shr 16 and 255) * 3 + (color shr 8 and 255) * 6 + (color and 255)
        if (luma > 240 && ++visible >= 12) return true
    }
    return false
}

fun Bitmap.hasPictureContent(): Boolean = hasPicture { x, y ->
    getPixel((2 * x + 1) * width / 32, (2 * y + 1) * height / 18)
}
