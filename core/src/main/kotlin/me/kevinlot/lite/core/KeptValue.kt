package me.kevinlot.lite.core

/** A value that a tool gives once for the session. No value and a failure are not kept: the next [get] tries again. */
class KeptValue<T : Any> {
    @Volatile
    var value: T? = null
        private set

    /** One search at a time: the projects can share the value. */
    @Synchronized
    fun <F : Failure> get(find: () -> Outcome<T?, F>): Outcome<T?, F> {
        value?.let { return Outcome.Ok(it) }
        return find().also { if (it is Outcome.Ok) value = it.value }
    }
}
