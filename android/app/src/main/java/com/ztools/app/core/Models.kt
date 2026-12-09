package com.ztools.app.core

enum class Kind { VIDEO, AUDIO, IMAGE }

data class Option(
    val label: String,
    val kind: Kind,
    val url: String,
    val ext: String = "",
    val headers: Map<String, String> = emptyMap(),
    val index: Int = 0,
)

data class ParseResult(
    val platform: String,
    val title: String,
    val author: String,
    val cover: String?,
    val durationSec: Long,
    val pageUrl: String,
    val options: List<Option>,
    /** 需要告诉用户的提示（比如“只取到部分图片”），空表示没有。 */
    val notice: String = "",
    /** 站点上的作品 ID（抖音等；取不到为空）。 */
    val workId: String = "",
) {
    val videos: List<Option> get() = options.filter { it.kind == Kind.VIDEO }
    val audios: List<Option> get() = options.filter { it.kind == Kind.AUDIO }
    val images: List<Option> get() = options.filter { it.kind == Kind.IMAGE }
}
