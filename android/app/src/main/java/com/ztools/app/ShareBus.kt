package com.ztools.app

import kotlinx.coroutines.flow.MutableStateFlow

/** 从其他 App“分享到瞬流”时，文本经由这里送到视图解析工具 */
object ShareBus {
    val pending = MutableStateFlow<String?>(null)
}
