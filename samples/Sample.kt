package com.acme.sample

import kotlin.math.max

/**
 * Tiny sample file to exercise the viewer's Kotlin support.
 * Shows a package, imports, top-level declarations, a class with a
 * primary constructor, a secondary constructor, a nested sealed
 * hierarchy, an enum, a data class, a companion object, and
 * expression-bodied functions.
 */

const val GREETING = "hello"
private const val MAX_ITEMS = 100

fun greet(name: String): String = "$GREETING, $name"

class Sample(val label: String, private var count: Int = 0) {

    private val items = mutableListOf<String>()

    constructor(label: String, initial: Int, seed: List<String>) : this(label, initial) {
        items += seed
    }

    fun add(item: String): Int {
        require(items.size < MAX_ITEMS) { "full" }
        items += item
        count = max(count + 1, items.size)
        return count
    }

    fun items(): List<String> = items.toList()

    override fun toString(): String =
        "Sample(label=$label, count=$count, items=$items)"

    enum class Severity(val code: Int) {
        INFO(0),
        WARNING(5),
        ERROR(10),
        CRITICAL(100);

        fun isFatal(): Boolean = this == ERROR || this == CRITICAL
    }

    data class Point(val x: Int, val y: Int) {
        init {
            require(x >= 0 && y >= 0) { "negative coords" }
        }

        fun translate(dx: Int, dy: Int) = Point(x + dx, y + dy)
    }

    sealed class Result<out T> {
        data class Ok<T>(val value: T) : Result<T>()
        data class Err(val message: String) : Result<Nothing>()
        object Pending : Result<Nothing>()
    }

    companion object {
        fun empty(label: String) = Sample(label)
    }
}
