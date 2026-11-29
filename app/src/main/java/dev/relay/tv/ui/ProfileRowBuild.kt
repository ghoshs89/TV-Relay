package dev.relay.tv.ui

/** Identifies one asynchronous row build, including when a profile is left and reopened. */
internal class ProfileRowBuild(private val profileId: String) {
    fun canPublish(activeProfileId: String, activeBuild: ProfileRowBuild?): Boolean =
        activeProfileId == profileId && activeBuild === this
}
