package dev.aaa1115910.bv.activities.video

import android.view.KeyEvent

// 上一页按下的确认键可能在新页面获得焦点后才松开，不能点击默认选中的视频。
internal fun isPreviousPageConfirmation(keyCode: Int, downTime: Long, pageCreatedAt: Long): Boolean =
    downTime < pageCreatedAt && when (keyCode) {
        KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER,
        KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_SPACE -> true
        else -> false
    }
