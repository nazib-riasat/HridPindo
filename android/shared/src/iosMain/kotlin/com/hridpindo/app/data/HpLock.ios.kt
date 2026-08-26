package com.hridpindo.app.data

import platform.Foundation.NSRecursiveLock

actual class HpLock actual constructor() {
    private val delegate = NSRecursiveLock()
    actual fun lock() = delegate.lock()
    actual fun unlock() = delegate.unlock()
}
