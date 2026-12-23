package com.smartdrive.dashcam

import android.content.Context
import android.os.Environment
import java.io.File

object ClipStore {
    const val PROTECTED_PREFIX = "LOCK_"
    const val MIN_FREE_BYTES = 300L * 1024L * 1024L
    const val GB = 1024.0 * 1024.0 * 1024.0

    fun dir(c: Context): File =
        File(c.getExternalFilesDir(Environment.DIRECTORY_MOVIES) ?: c.filesDir, "SmartDrive").apply { mkdirs() }

    fun tripsDir(c: Context): File =
        File(c.getExternalFilesDir(null) ?: c.filesDir, "Trips").apply { mkdirs() }

    fun clips(c: Context): List<File> =
        dir(c).listFiles()?.filter { it.isFile && it.name.endsWith(".mp4") }
            ?.sortedByDescending { it.lastModified() } ?: emptyList()

    fun isProtected(f: File): Boolean = f.name.startsWith(PROTECTED_PREFIX)

    fun srtOf(f: File): File = File(f.parentFile, f.nameWithoutExtension + ".srt")

    fun protect(f: File): File {
        if (isProtected(f) || !f.exists()) return f
        val target = File(f.parentFile, PROTECTED_PREFIX + f.name)
        val oldSrt = srtOf(f)
        if (!f.renameTo(target)) return f
        if (oldSrt.exists()) oldSrt.renameTo(srtOf(target))
        return target
    }

    fun unprotect(f: File): File {
        if (!isProtected(f) || !f.exists()) return f
        val target = File(f.parentFile, f.name.removePrefix(PROTECTED_PREFIX))
        val oldSrt = srtOf(f)
        if (!f.renameTo(target)) return f
        if (oldSrt.exists()) oldSrt.renameTo(srtOf(target))
        return target
    }

    fun delete(f: File) {
        f.delete()
        srtOf(f).delete()
    }

    fun usedBytes(c: Context): Long = dir(c).listFiles()?.sumOf { it.length() } ?: 0L

    /** Deletes the oldest unprotected clips until usage is under the limit and the device keeps free space. */
    fun enforceQuota(c: Context, limitBytes: Long, keep: File?): Int {
        val d = dir(c)
        var used = usedBytes(c)
        var removed = 0
        val candidates = clips(c).filter { !isProtected(it) && it != keep }.sortedBy { it.lastModified() }
        for (f in candidates) {
            if (used <= limitBytes && d.usableSpace >= MIN_FREE_BYTES) break
            val size = f.length() + srtOf(f).length()
            delete(f)
            used -= size
            removed++
        }
        return removed
    }

    fun deleteUnprotected(c: Context, keep: File?): Int {
        var n = 0
        clips(c).filter { !isProtected(it) && it != keep }.forEach { delete(it); n++ }
        return n
    }
}
