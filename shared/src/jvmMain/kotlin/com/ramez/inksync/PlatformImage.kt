package com.ramez.inksync

import androidx.compose.ui.graphics.ImageBitmap

/**
 * The desktop window arrives in a later step; until then the JVM build carries the same engine with
 * no image decoder. Returning null keeps the shared renderer compiling and drawing everything else.
 */
actual fun decodeImageBitmap(path: String): ImageBitmap? = null
