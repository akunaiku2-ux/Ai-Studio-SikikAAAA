package app.aistudio.mobile.platform.chat

import app.aistudio.mobile.contract.CoreError

/**
 * Pemetaan CoreError ke pesan Bahasa Indonesia yang jelas (Treaty B.5/C.5.4).
 * Detail mentah dipotong agar pesan UI tetap pendek dan tidak membocorkan data panjang.
 */
object ErrorMapping {

    fun indonesian(error: CoreError): String = when (error) {
        is CoreError.BadRequest -> "Permintaan ditolak server (400): ${error.detail.trimmed()}"
        is CoreError.Unauthorized ->
            "Sesi berakhir atau API Key tidak sah (401). Periksa API Key, atau sambungkan ulang Drive."
        is CoreError.Forbidden -> "Akses ditolak (403). Akun atau API Key tidak memiliki izin untuk tindakan ini."
        is CoreError.RateLimited -> {
            val wait = error.retryAfterSeconds?.let { " Coba lagi dalam $it detik." } ?: " Coba lagi beberapa saat lagi."
            "Kuota API habis (429).$wait"
        }
        is CoreError.Network -> "Tidak dapat terhubung ke server. Periksa koneksi internet. (${error.detail.trimmed()})"
        is CoreError.Timeout -> "Permintaan kehabisan waktu. Coba lagi."
        is CoreError.Cancelled -> "Dibatalkan. Teks yang sudah sampai tetap tersimpan."
        is CoreError.Parse -> "Respons server tidak dapat dibaca. (${error.detail.trimmed()})"
        is CoreError.Internal -> "Terjadi kesalahan internal. (${error.detail.trimmed()})"
    }

    fun indonesian(throwable: Throwable): String = when (throwable) {
        is CoreError -> indonesian(throwable)
        else -> (throwable.message?.takeIf { it.isNotBlank() } ?: "Terjadi kesalahan yang tidak terduga.").trimmed()
    }

    private fun String.trimmed(max: Int = 140): String =
        if (length <= max) this else take(max) + "…"
}
