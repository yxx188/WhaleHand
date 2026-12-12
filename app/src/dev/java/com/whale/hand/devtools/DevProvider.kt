package com.whale.hand.devtools

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Intent
import android.database.Cursor
import android.net.Uri

class DevProvider : ContentProvider() {

    override fun onCreate(): Boolean {
        val ctx = context ?: return false
        DevToolsHost.install { c ->
            c.startActivity(
                Intent(c, DevHomeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
        runCatching {
            com.whale.hand.agent.FeatureFlags.set(ctx, "tree_crop", true)
            com.whale.hand.agent.FeatureFlags.set(ctx, "page_summary", true)
        }
        return true
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null

    override fun getType(uri: Uri): String? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
}
