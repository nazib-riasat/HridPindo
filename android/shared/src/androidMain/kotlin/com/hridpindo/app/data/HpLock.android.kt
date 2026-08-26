package com.hridpindo.app.data

import java.util.concurrent.locks.ReentrantLock

actual class HpLock actual constructor() {
    private val delegate = ReentrantLock()
    actual fun lock() = delegate.lock()
    actual fun unlock() = delegate.unlock()
}
