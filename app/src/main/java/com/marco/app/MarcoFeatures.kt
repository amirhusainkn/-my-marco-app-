package com.marco.app

import android.content.Context

fun getMarcoModelAssetPath(context: Context? = null): String {
    return "model-en-us"
}

fun handleMarcoFeaturesInput(
    context: Context,
    input: String
): String? {
    val clean = input.trim()
    if (clean.isEmpty()) return null
    return null
}

