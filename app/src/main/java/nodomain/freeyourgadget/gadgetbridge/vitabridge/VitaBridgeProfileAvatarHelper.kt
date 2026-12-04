/*  Copyright (C) 2026 VitaBridge contributors

    This file is part of VitaBridge / Gadgetbridge.

    Gadgetbridge is free software: you can redistribute it and/or modify
    it under the terms of the GNU Affero General Public License as published
    by the Free Software Foundation, either version 3 of the License, or
    (at your option) any later version.

    Gadgetbridge is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU Affero General Public License for more details.

    You should have received a copy of the GNU Affero General Public License
    along with this program.  If not, see <https://www.gnu.org/licenses/>. */
package nodomain.freeyourgadget.gadgetbridge.vitabridge

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.Drawable
import android.net.Uri
import androidx.core.graphics.drawable.RoundedBitmapDrawableFactory
import nodomain.freeyourgadget.gadgetbridge.R
import org.slf4j.LoggerFactory
import java.io.File
import java.io.FileOutputStream
import kotlin.math.min

/**
 * Manages user profile avatar storage in app-private internal files (`filesDir/vitabridge_profile_avatar.jpg`).
 * Survives app updates, never pollutes the user's photo gallery, and renders circular drawables cleanly.
 */
object VitaBridgeProfileAvatarHelper {
    private val LOG = LoggerFactory.getLogger(VitaBridgeProfileAvatarHelper::class.java)
    private const val AVATAR_FILENAME = "vitabridge_profile_avatar.jpg"
    private const val TARGET_SIZE_PX = 256

    @JvmStatic
    fun avatarFile(context: Context): File = File(context.applicationContext.filesDir, AVATAR_FILENAME)

    @JvmStatic
    fun hasCustomAvatar(context: Context): Boolean {
        val f = avatarFile(context)
        return f.exists() && f.length() > 0L
    }

    @JvmStatic
    fun saveAvatarFromUri(context: Context, uri: Uri): Boolean {
        return try {
            val resolver = context.contentResolver
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return false

            var sampleSize = 1
            while ((bounds.outWidth / sampleSize) > TARGET_SIZE_PX * 2 &&
                (bounds.outHeight / sampleSize) > TARGET_SIZE_PX * 2
            ) {
                sampleSize *= 2
            }

            val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
            val decoded = resolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, decodeOpts)
            } ?: return false

            val squareSide = min(decoded.width, decoded.height)
            val offsetX = (decoded.width - squareSide) / 2
            val offsetY = (decoded.height - squareSide) / 2
            val cropped = Bitmap.createBitmap(decoded, offsetX, offsetY, squareSide, squareSide)
            if (cropped !== decoded) decoded.recycle()

            val scaled = if (squareSide != TARGET_SIZE_PX) {
                Bitmap.createScaledBitmap(cropped, TARGET_SIZE_PX, TARGET_SIZE_PX, true).also {
                    if (it !== cropped) cropped.recycle()
                }
            } else {
                cropped
            }

            val dest = avatarFile(context)
            FileOutputStream(dest).use { out ->
                scaled.compress(Bitmap.CompressFormat.JPEG, 90, out)
                out.flush()
            }
            scaled.recycle()
            true
        } catch (e: Exception) {
            LOG.warn("Failed saving custom profile avatar from {}", uri, e)
            false
        }
    }

    @JvmStatic
    fun loadCircularDrawable(context: Context): Drawable? {
        val file = avatarFile(context)
        if (!file.exists() || file.length() <= 0L) return null
        return runCatching {
            val bmp = BitmapFactory.decodeFile(file.absolutePath) ?: return null
            RoundedBitmapDrawableFactory.create(context.resources, bmp).apply {
                isCircular = true
                setAntiAlias(true)
            }
        }.getOrNull()
    }

    @JvmStatic
    fun clearAvatar(context: Context): Boolean {
        val file = avatarFile(context)
        return !file.exists() || file.delete()
    }

    @JvmStatic
    fun formatSummary(context: Context): String {
        val file = avatarFile(context)
        return if (hasCustomAvatar(context)) {
            context.getString(R.string.vb_r2_hc_avatar_custom_summary, file.name)
        } else {
            context.getString(R.string.vb_r2_hc_avatar_default_summary)
        }
    }
}
