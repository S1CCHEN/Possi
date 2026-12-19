package com.possi.tvbox

import android.app.Application
import androidx.annotation.Keep

/**
 * 全局 Application。
 *
 * 魅族 Flyme 的「深色模式」会对未适配的第三方应用做窗口级强制反色
 * （window flag: MEIZU_FLAG_FORCED_REVERSE_COLOR），无视主题里的
 * android:forceDarkAllowed=false。实测在 Flyme 深色模式下会把 Possi 手机版
 * 深色主题里的白色 Accent 按钮反成深灰、浅色主题整体反成黑底，配色全乱。
 *
 * Flyme 的 MzNightModeManager 会调用 Application 上的 mzNightModeUseOf()，
 * 返回 2 = 禁止系统对本应用做夜间颜色处理；明暗两套配色由 PhoneTheme（phoneDark）自己切换。
 */
class PossiApp : Application() {
    @Keep
    fun mzNightModeUseOf(): Int = 2
}