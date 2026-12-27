package sk.awantech.stem.ui.pair

import android.content.Context
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning

/**
 * Google's scanner screen, which needs no camera permission of ours.
 * [onUnavailable] is called when Google Play services cannot provide it;
 * closing the scanner calls neither.
 */
fun scanQrCode(context: Context, onCode: (String) -> Unit, onUnavailable: () -> Unit) {
    val options = GmsBarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_QR_CODE).build()
    GmsBarcodeScanning.getClient(context, options).startScan()
        .addOnSuccessListener { onCode(it.rawValue.orEmpty()) }
        .addOnFailureListener { onUnavailable() }
}
