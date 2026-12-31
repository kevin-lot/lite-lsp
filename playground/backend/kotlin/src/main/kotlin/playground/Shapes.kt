package playground

sealed interface Shape {
    val name: String

    fun area(): Double
}

data class Circle(
    val radius: Double,
) : Shape {
    override val name = "circle"

    override fun area(): Double {
        return Math.PI * radius * radius
    }
}

fun Circle.scaled(factor: Double): Circle {
    return copy(radius = radius * factor)
}

data class Rectangle(
    val width: Double,
    val height: Double,
) : Shape {
    override val name = "rectangle"

    override fun area(): Double {
        return width * height
    }
}

/** An extension: Ctrl+Click on `largest()` in Main.kt lands here. */
fun List<Shape>.largest(): Shape? {
    return maxByOrNull { it.area() }
}
