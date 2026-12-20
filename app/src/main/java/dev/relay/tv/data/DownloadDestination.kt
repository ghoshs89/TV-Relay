package dev.relay.tv.data

import dev.relay.tv.data.smb.SmbCredentialStore
import java.io.File

/** Persist the selected directory, but resolve it against fresh mounted roots on every transfer. */
sealed interface DownloadDestination {
    val path: String

    data class Smb(val id: String) : DownloadDestination {
        init { require(SmbCredentialStore.validId(id)) }
        override val path get() = "smb:$id"
    }

    data class LegacyTree(override val path: String) : DownloadDestination

    data class Local(val root: DownloadPlace, val directory: File) : DownloadDestination {
        override val path get() = directory.absolutePath

        fun child(name: String, create: Boolean = false): Local? {
            if (name.isBlank() || name.length > 120 || name == "." || name == ".." ||
                name.any { it == '/' || it == '\\' || it.isISOControl() }) return null
            val child = directory.resolve(name)
            if (!confined(File(root.path), child)) return null
            if (create && !child.isDirectory && !child.mkdir()) return null
            return open(root, child)
        }

        fun children(): List<Local> = directory.listFiles().orEmpty()
            .mapNotNull { child(it.name) }.sortedBy { it.directory.name.lowercase() }

        fun parent(): Local? = directory.parentFile?.let { open(root, it) }
    }

    companion object {
        fun smb(path: String): Smb? = if (path.startsWith("smb:"))
            path.substring(4).takeIf(SmbCredentialStore::validId)?.let(::Smb) else null

        // A symlink inside the app's folder must never redirect a create, resume or delete.
        internal fun confined(root: File, file: File): Boolean = runCatching {
            val relative = file.absoluteFile.relativeTo(root.absoluteFile)
            relative.path.split(File.separatorChar).none { it == ".." } &&
                file.path.split(File.separatorChar).none { it == ".." || it == "." } &&
                file.canonicalFile == root.canonicalFile.resolve(relative).absoluteFile
        }.getOrDefault(false)

        private fun open(root: DownloadPlace, dir: File): Local? =
            if (!root.isFolderPick && !root.isSmb && confined(File(root.path), dir) && dir.isDirectory && dir.canWrite())
                Local(root, dir) else null

        fun resolve(allowed: List<DownloadPlace>, setting: String): DownloadDestination? {
            val selected = if (setting.isEmpty()) allowed.firstOrNull { !it.isSmb }?.path ?: return null else setting
            return allowed.firstNotNullOfOrNull { root ->
                when {
                    root.path.startsWith("smb:") -> if (selected == root.path) smb(selected) else null
                    root.isFolderPick -> if (selected == root.path) LegacyTree(selected) else null
                    selected == root.path || selected.startsWith(root.path + File.separator) -> open(root, File(selected))
                    else -> null
                }
            }
        }
    }
}
