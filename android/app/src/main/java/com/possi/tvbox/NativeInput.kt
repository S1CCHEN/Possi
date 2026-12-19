package com.possi.tvbox

import android.app.Activity

/**
 * 原生输入框的外壳。
 *
 * 网页版的输入走 PossiInputDialog（那套弹窗是照着网页尺寸手写 View 的），
 * 但它是包内可见的，ui 包直接用不了；这里开一个公开入口给原生界面用。
 */
object NativeInput {

    fun show(
        act: Activity,
        title: String,
        message: String,
        initial: String,
        hint: String,
        onResult: (String?) -> Unit
    ) {
        if (act.isFinishing) return
        PossiInputDialog.show(act, title, message, initial, hint) { text -> onResult(text) }
    }
}
