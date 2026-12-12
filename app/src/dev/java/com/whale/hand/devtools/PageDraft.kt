package com.whale.hand.devtools

import android.graphics.RectF

data class BoxDraft(
    val rel: RectF,
    var label: String = "",
    var kind: String = "tap",
    var target: String = "",
    var note: String = "",
    var dynamic: Boolean = false,
    var desc: String = ""
)

data class PageDraft(
    val pkgId: String,
    val appPackage: String,
    val pageId: String,
    val pageName: String,
    val boxes: List<BoxDraft>
)