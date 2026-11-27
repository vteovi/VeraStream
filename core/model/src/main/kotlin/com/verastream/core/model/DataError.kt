package com.verastream.core.model

/** 统一的数据层错误，UI 依据类型给出不同提示与动作。 */
sealed interface DataError {
    val message: String?

    data class Network(override val message: String? = null) : DataError
    data class Timeout(override val message: String? = null) : DataError
    data class Http(val code: Int, override val message: String? = null) : DataError
    data class Parse(override val message: String? = null) : DataError
    data class Unsupported(override val message: String? = null) : DataError
    data class Empty(override val message: String? = null) : DataError
    data class SourceDead(override val message: String? = null) : DataError
    data class Unknown(override val message: String? = null) : DataError
}
