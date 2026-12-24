package com.ramez.inksync

/**
 * Writing a notebook file so a crash cannot destroy the last good copy.
 *
 * A save writes a sibling `.tmp` file, flushes it to disk, keeps the previous file as `.bak`, and
 * only then swaps the new file into place with a single rename, which the filesystem does
 * atomically. A save interrupted at any point leaves either the old file or the new one, never a
 * half-written notebook.
 */
expect object Disk {
    /** Replaces [path] with [text] atomically. Returns false and leaves [path] alone on failure. */
    fun writeAtomically(path: String, text: String): Boolean

    /** Reads [path], or null when it does not exist or cannot be read. */
    fun readOrNull(path: String): String?

    /** True when [path] exists. */
    fun exists(path: String): Boolean

    /** Deletes [path] if it exists. */
    fun delete(path: String)
}

/** The path of the previous copy a save keeps beside the live file. */
fun backupPathOf(path: String): String = "$path.bak"

/** The path of the half-written file a save uses before the swap. */
fun tempPathOf(path: String): String = "$path.tmp"

/**
 * Reads a notebook file, falling back to the previous copy when the live file is missing or does not
 * parse. When the backup is what saved the notebook, it is written back so the next read is normal.
 *
 * Returns the text to parse, or null when neither copy is usable.
 */
fun readWithRecovery(path: String, parses: (String) -> Boolean): String? {
    val live = Disk.readOrNull(path)
    if (live != null && parses(live)) return live
    val backup = Disk.readOrNull(backupPathOf(path))
    if (backup != null && parses(backup)) {
        Disk.writeAtomically(path, backup)
        return backup
    }
    return null
}
