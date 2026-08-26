package com.hridpindo.app.data

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import platform.Foundation.NSData
import platform.posix.memcpy

/**
 * iOS-only upload shim: converts NSData → ByteArray with one memcpy (a
 * per-byte Swift↔Kotlin bridge loop would crawl on a 10 MB PDF) and hands it
 * to the same PatientRepo.uploadMedicalRecord path Android uses — bucket,
 * path shape, and medical_records insert all identical.
 */
object IosUpload {
    @OptIn(ExperimentalForeignApi::class)
    fun toByteArray(data: NSData): ByteArray {
        val n = data.length.toInt()
        if (n == 0) return ByteArray(0)
        val out = ByteArray(n)
        out.usePinned { pinned -> memcpy(pinned.addressOf(0), data.bytes, data.length) }
        return out
    }

    suspend fun uploadMedicalRecord(fileName: String, mimeType: String?, data: NSData) {
        PatientRepo.uploadMedicalRecord(fileName, mimeType, toByteArray(data))
    }
}
