package com.aurel.home

import android.content.Context
import java.io.File

/** Where the app keeps its own files. */
class Paths(ctx: Context) {
    val root: File = ctx.filesDir
}
