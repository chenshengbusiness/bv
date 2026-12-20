package dev.aaa1115910.bv.util

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Rect
import dev.aaa1115910.bv.player.hasPictureContent
import kotlinx.coroutines.withContext
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.IntRect
import dev.aaa1115910.biliapi.entity.video.VideoShot
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import java.util.concurrent.ConcurrentHashMap

// Keep only the last sprite sheet across the transition. No extra download or video decoder.
fun VideoShot.tailPreview(): (suspend () -> Bitmap?)? {
    val columns = imageCountX
    val rows = imageCountY
    if (columns <= 0 || rows <= 0 || times.isEmpty()) return null
    val cells = columns * rows
    val last = times.lastIndex
    val data = images.getOrNull(last / cells) ?: return null
    val end = last % cells
    return {
        withContext(Dispatchers.IO) {
            runCatching {
                @Suppress("DEPRECATION")
                val decoder = BitmapRegionDecoder.newInstance(data, 0, data.size, false)
                    ?: return@runCatching null
                try {
                    val w = decoder.width / columns
                    val h = decoder.height / rows
                    val options = BitmapFactory.Options().apply {
                        inSampleSize = 1
                        while (maxOf(w, h) / inSampleSize > 512) inSampleSize *= 2
                    }
                    for (index in end downTo (end - 4).coerceAtLeast(0)) {
                        val x = index % columns * w
                        val y = index / columns * h
                        val frame = decoder.decodeRegion(Rect(x, y, x + w, y + h), options) ?: continue
                        if (frame.hasPictureContent()) return@runCatching frame
                        frame.recycle()
                    }
                    null
                } finally {
                    decoder.recycle()
                }
            }.getOrNull()
        }
    }
}

suspend fun VideoShot.getSpriteFrame(time: Int, cache: VideoShotImageCache): SpriteFrame {
    val index = findClosestValueIndex(times, time.toUShort())
    val singleImgCount = imageCountX * imageCountY
    val imagesIndex = index / singleImgCount
    val imageIndex = index % singleImgCount

    // 使用传入的 cache 实例，而不是全局单例
    val spriteSheet = cache.getOrDecodeImage(
        imagesIndex,
        images[imagesIndex]!!
    ).asImageBitmap()

    val cellWidth = spriteSheet.width / imageCountX
    val cellHeight = spriteSheet.height / imageCountY

    // 计算该帧在大图中的具体坐标
    val left = (imageIndex % imageCountX) * cellWidth
    val top = (imageIndex / imageCountX) * cellHeight

    return SpriteFrame(
        spriteSheet = spriteSheet,
        srcRect = IntRect(left, top, left + cellWidth, top + cellHeight)
    )
}

private fun findClosestValueIndex(array: List<UShort>, target: UShort): Int {
    var left = 0
    var right = array.size - 1
    while (left < right) {
        val mid = left + (right - left) / 2
        if (array[mid] < target) {
            left = mid + 1
        } else {
            right = mid
        }
    }
    return left
}

class VideoShotImageCache {
    private val memoryCache = LruCache<Int, Bitmap>(3) // 缓存3张大图
    private val activeTasks = ConcurrentHashMap<Int, Deferred<Bitmap>>()

    companion object {
        val bitmapOptions = BitmapFactory.Options().apply {
            inPreferredConfig = Bitmap.Config.RGB_565
            inScaled = false
            inSampleSize = 2
        }
    }

    suspend fun getOrDecodeImage(imagesIndex: Int, imageData: ByteArray): Bitmap = coroutineScope {
        memoryCache.get(imagesIndex)?.let { return@coroutineScope it }

        val task = activeTasks.getOrPut(imagesIndex) {
            async(Dispatchers.IO) {
                val decoded = BitmapFactory.decodeByteArray(imageData, 0, imageData.size, bitmapOptions)
                memoryCache.put(imagesIndex, decoded)
                decoded
            }
        }
        try {
            return@coroutineScope task.await()
        } finally {
            activeTasks.remove(imagesIndex)
        }
    }
}

// 包装了大图（精灵图）和小图对应的矩形区域
data class SpriteFrame(
    val spriteSheet: ImageBitmap,
    val srcRect: IntRect
)
