package dev.aaa1115910.biliapi.entity.video.season

/** 只翻转明确倒序的整个分组，不重排混合顺序、同一时间发布或信息不完整的合集。 */
internal inline fun <T> List<T>.oldestFirstBy(published: (T) -> Long?): List<T> {
    if (size < 2) return this
    var previous = published(first()) ?: return this
    var descending = false
    for (i in 1 until size) {
        val current = published(this[i]) ?: return this
        if (current > previous) return this
        if (current < previous) descending = true
        previous = current
    }
    return if (descending) asReversed() else this
}

private val fullDate = Regex("""(\d{4})[-./年](\d{1,2})[-./月](\d{1,2})日?(?:\s+\d{1,2}:\d{2})?""")

/** App 端只有显示文案。不猜测缺少年份的日期，避免跨年时判断相反。 */
internal fun publicationDateKey(text: String): Long? {
    val match = fullDate.matchEntire(text.trim()) ?: return null
    val (year, month, day) = match.destructured
    if (month.toInt() !in 1..12 || day.toInt() !in 1..31) return null
    return year.toLong() * 10_000 + month.toInt() * 100 + day.toInt()
}
