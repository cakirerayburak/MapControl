package com.mapcontrol.sim

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import java.io.File
import java.io.FileNotFoundException

/**
 * Gösterge yakalamasını okutan content provider (yalnız debug):
 * `content://com.mapcontrol.sim.capture/cluster.png` → filesDir/cluster-sim/cluster.png.
 * PNG'nin yazılması ClusterSimActivity.capture()'da yapılır; burada yalnız dosya akışı verilir.
 */
class SimCaptureProvider : ContentProvider() {

    override fun onCreate(): Boolean = true

    /**
     * `content call --uri content://com.mapcontrol.sim.capture --method stat`: son yakalamanın zaman damgası (ms) ve
     * boyutu (dosya yoksa -1). `start-simulator.sh capture` eski kareyi yeni yazılan kareyle karıştırmamak için izler.
     */
    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        val file = context?.let { File(it.filesDir, "cluster-sim/$FILE") }?.takeIf { it.exists() }
        return Bundle().apply {
            putLong("mtime", file?.lastModified() ?: -1L)
            putLong("size", file?.length() ?: -1L)
        }
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor? {
        if (uri.lastPathSegment != FILE) {
            throw IllegalArgumentException("Bilinmeyen yol: $uri — yalnız $FILE")
        }
        val context = context ?: throw FileNotFoundException("context yok")
        val file = File(context.filesDir, "cluster-sim/$FILE")
        if (!file.exists()) {
            throw FileNotFoundException("Önce CAPTURE yayını yapın: $file yok")
        }
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?,
                       selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null

    override fun getType(uri: Uri): String = "image/png"

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

    override fun update(uri: Uri, values: ContentValues?, selection: String?,
                        selectionArgs: Array<out String>?): Int = 0

    private companion object {
        const val FILE = "cluster.png"
    }
}
