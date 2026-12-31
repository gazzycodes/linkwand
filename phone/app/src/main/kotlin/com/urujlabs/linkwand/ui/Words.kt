package com.urujlabs.linkwand.ui

import android.graphics.*
import android.widget.*

fun bytes(b: Long) =
    when {
        b < 1000 -> "$b B"
        b < 1_000_000 -> "${b / 1000} KB"
        b < 1_000_000_000 -> if (b < 10_000_000) "%.1f MB".format(b / 1e6) else "${b / 1_000_000} MB"
        else -> "%.1f GB".format(b / 1e9)
    }

fun ago(t: Long): String {
    val s = (System.currentTimeMillis() - t) / 1000
    return when {
        s < 60 -> "just now"
        s < 3600 -> "${s / 60} min ago"
        s < 86400 -> java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(t)
        else -> java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM).format(t)
    }
}

fun fileIcon(n: String, dir: Boolean) =
    if (dir) "folder"
    else
        when (n.substringAfterLast('.', "").lowercase()) {
            "jpg",
            "jpeg",
            "png",
            "webp",
            "gif",
            "heic",
            "bmp",
            "svg" -> "image"
            "mp4",
            "mov",
            "mkv",
            "avi",
            "webm" -> "film"
            "mp3",
            "m4a",
            "wav",
            "flac",
            "ogg" -> "music"
            "zip",
            "rar",
            "7z",
            "gz" -> "archive"
            "pdf",
            "txt",
            "doc",
            "docx",
            "md",
            "xlsx",
            "pptx" -> "file-text"
            else -> "file"
        }
