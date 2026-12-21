package me.kevinlot.lite.core

/** A value that a tool gives once for the session. A failure (null) is not kept: the next [get] tries again. */
class KeptValue<T : Any> {
    @Volatile
    var value: T? = null
        private set

    /** One search at a time: the projects can share the value. */
    @Synchronized
    fun get(find: () -> T?): T? = value ?: find().also { value = it }
}
