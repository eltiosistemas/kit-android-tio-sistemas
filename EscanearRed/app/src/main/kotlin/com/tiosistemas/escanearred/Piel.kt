// Los temas: cuatro de terminal y uno claro.
package com.tiosistemas.escanearred

import android.graphics.Typeface

enum class Piel(val titulo: String, val oscura: Boolean, val tinta: Int, val gris: Int, val carta: Int, val claro: Int, val linea: Int, val nivel: IntArray, val dialogo: Int, val menu: Int) {
    MATRIX("Matrix", true, 0xFF6CFF8E.toInt(), 0xFF58B070.toInt(), 0xFF030D07.toInt(), 0xFF0C2816.toInt(), 0xFF1F6B3A.toInt(), NEON, R.style.DialogoMatrix, R.style.MenuMatrix),
    AMBAR("Ámbar retro", true, 0xFFFFC24A.toInt(), 0xFFC2903C.toInt(), 0xFF0D0802.toInt(), 0xFF2B1D06.toInt(), 0xFF7A5514.toInt(), NEON, R.style.DialogoAmbar, R.style.MenuAmbar),
    CYBER("Cyberpunk", true, 0xFF6FF3FF.toInt(), 0xFF82A2D6.toInt(), 0xFF070816.toInt(), 0xFF1B1640.toInt(), 0xFFD6249F.toInt(), NEON, R.style.DialogoCyber, R.style.MenuCyber),
    ROJO("Alerta roja", true, 0xFFFF8579.toInt(), 0xFFC4716B.toInt(), 0xFF0E0303.toInt(), 0xFF300C0C.toInt(), 0xFF8A2424.toInt(), NEON, R.style.DialogoRojo, R.style.MenuRojo),
    CLARO("Claro", false, 0xFF14212B.toInt(), 0xFF4C5963.toInt(), -1, 0xFFE4E9ED.toInt(), 0xFFD3DAE0.toInt(), intArrayOf(0xFF17693A.toInt(), 0xFF8A5A00.toInt(), 0xFFB01226.toInt()), R.style.DialogoClaro, R.style.MenuClaro);

    /** El fondo de la pantalla y el texto que va encima. */
    val fondo get() = if (oscura) carta or 0xFF000000.toInt() else 0xFFF1F4F6.toInt()
    val sobreFondo get() = tinta
    val letra: Typeface get() = if (oscura) Typeface.MONOSPACE else Typeface.DEFAULT
    val fuerte: Typeface get() = if (oscura) Typeface.create(Typeface.MONOSPACE, Typeface.BOLD) else Typeface.create("sans-serif-medium", Typeface.BOLD)
    companion object { var hoy = MATRIX }
}
private val NEON = intArrayOf(0xFF4DFF88.toInt(), 0xFFFFD02E.toInt(), 0xFFFF5A4D.toInt())


/** Colores con significado, legibles en los temas oscuros y en el claro. */
fun color(n: String): Int = if (Piel.hoy.oscura) when (n) { "verde" -> 0xFF50E68C; "cian" -> 0xFF5AD7FF; "amarillo" -> 0xFFFFCD5A; "naranja" -> 0xFFFFA050; "rojo" -> 0xFFFF6E64; "morado" -> 0xFFDC96FF; else -> 0xFF9FB0C0 }.toInt()
else when (n) { "verde" -> 0xFF17693A; "cian" -> 0xFF0B5C8A; "amarillo" -> 0xFF7A5300; "naranja" -> 0xFF9A4300; "rojo" -> 0xFFB01226; "morado" -> 0xFF7A2A9E; else -> 0xFF4C5963 }.toInt()
fun tono(h: Host) = color(if (h.perdido) "rojo" else if (h.router) "morado" else if (h.yo) "amarillo" else if (h.abiertos.isNotEmpty()) "naranja" else "verde")
fun tonoTag(t: String) = color(when (t) { "host.up", "endpoint.new", "endpoint.back" -> "verde"; "port.open" -> "amarillo"; "svc.found", "name" -> "cian"; "endpoint.lost", "error" -> "rojo"; "recon", "ticker" -> "morado"; "scan.start", "scan.done", "scan.stop" -> "naranja"; else -> "gris" })
