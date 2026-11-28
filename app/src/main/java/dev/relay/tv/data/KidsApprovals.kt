package dev.relay.tv.data

/** Keys of a kids profile's approvals for titles without an age certificate ([Profile.kidsApproved]). */
object KidsApprovals {
    fun titleKey(groupKey: String): String = "t:$groupKey"

    fun categoryKey(tv: Boolean, categoryId: String): String = (if (tv) "c:series:" else "c:vod:") + categoryId

    fun toggle(list: List<String>, key: String): List<String> = if (key in list) list - key else list + key
}
