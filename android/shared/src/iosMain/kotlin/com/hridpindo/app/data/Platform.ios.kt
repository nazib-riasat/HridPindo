package com.hridpindo.app.data

import platform.Foundation.NSDate
import platform.Foundation.NSISO8601DateFormatWithFractionalSeconds
import platform.Foundation.NSISO8601DateFormatWithInternetDateTime
import platform.Foundation.NSISO8601DateFormatter
import platform.Foundation.dateWithTimeIntervalSince1970
import platform.Foundation.timeIntervalSince1970
import platform.UIKit.UIDevice

actual object Platform {
    // NSISO8601DateFormatter is thread-safe (unlike the classic NSDateFormatter).
    private val iso = NSISO8601DateFormatter().apply {
        formatOptions = NSISO8601DateFormatWithInternetDateTime or NSISO8601DateFormatWithFractionalSeconds
    }

    actual fun epochMillis(): Long = (NSDate().timeIntervalSince1970 * 1000.0).toLong()

    actual fun isoNow(): String = iso.stringFromDate(NSDate())

    actual fun isoFromEpochMillis(ms: Long): String =
        iso.stringFromDate(NSDate.dateWithTimeIntervalSince1970(ms / 1000.0))

    actual fun deviceModel(): String =
        "Apple ${UIDevice.currentDevice.model} (${UIDevice.currentDevice.systemName} ${UIDevice.currentDevice.systemVersion})"
}
