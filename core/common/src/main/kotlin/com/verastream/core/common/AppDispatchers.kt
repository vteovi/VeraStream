package com.verastream.core.common

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers

/** 协程调度器抽象，便于单测替换。 */
interface AppDispatchers {
    val io: CoroutineDispatcher get() = Dispatchers.IO
    val default: CoroutineDispatcher get() = Dispatchers.Default
    val main: CoroutineDispatcher get() = Dispatchers.Main
}

object DefaultAppDispatchers : AppDispatchers
