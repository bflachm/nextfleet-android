// SPDX-FileCopyrightText: 2026 Beat
// SPDX-License-Identifier: GPL-3.0-or-later

package nextfleet.android

import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Der QR-Aufkleber, den NextFleet zu jedem Fahrzeug druckt: `…/apps/nextfleet/?vehicle=<uuid>&entry=new`. */
object Sticker {
    /** Die `uuid` des Fahrzeugs oder `null`, wenn der Code kein Aufkleber von NextFleet ist. */
    fun vehicleUuid(text: String): String? {
        val url = text.trim().toHttpUrlOrNull() ?: return null
        if (!url.encodedPath.trimEnd('/').endsWith("/apps/nextfleet")) return null
        return url.queryParameter("vehicle")?.takeIf { it.isNotBlank() }
    }

    /** Liest einen QR-Code aus einem Graustufenbild, dessen Zeilen je `stride` Bytes belegen. */
    fun read(luminance: ByteArray, stride: Int, width: Int, height: Int): String? {
        val source = PlanarYUVLuminanceSource(luminance, stride, height, 0, 0, width, height, false)
        return try {
            QRCodeReader().decode(BinaryBitmap(HybridBinarizer(source)), mapOf(DecodeHintType.TRY_HARDER to true)).text
        } catch (_: ReaderException) {
            null
        }
    }
}
