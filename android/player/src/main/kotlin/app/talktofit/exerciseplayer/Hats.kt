package app.talktofit.exerciseplayer

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.opengl.GLES30.*
import android.opengl.GLUtils
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** A hat on the head of the body. The web player draws the same ones, see `web/src/player/index.ts`. */
enum class ExerciseHat { SANTA, BSJ }

/**
 * The shape of the head in the rest pose, measured from the skin: its top, the outline at the
 * forehead where a brim sits, and how far out the skin reaches at each height and direction.
 */
internal class Head(skin: Skin) {
    val top = FloatArray(3)
    val width: Float

    /** The middle of the outline at the forehead, and half its width and depth. */
    val brim = FloatArray(3)
    var halfX = 0.08f
        private set
    var halfZ = 0.1f
        private set
    private val shape = FloatArray(ROWS * COLS)
    private val low: Float
    val high: Float

    init {
        val rest = skin.rest
        val spans = skin.spans
        val bones = skin.bones
        val bind = skin.bind
        val head = skin.headJoint
        fun weight(i: Int, c: Int): Float {
            var w = 0f
            for (j in 0..<spans[i]) if (bones[c + j].toInt() == head) w += bind[4 * (c + j) + 3]
            return w
        }
        // Skin that only the head moves: its highest point, and its width a little lower.
        val only = ArrayList<Int>()
        var c = 0
        for (i in spans.indices) {
            if (weight(i, c) > 0.98f) only += i
            c += spans[i]
        }
        var highest = Float.NEGATIVE_INFINITY
        for (i in only) highest = max(highest, rest[3 * i + 1])
        var x0 = Float.POSITIVE_INFINITY
        var x1 = Float.NEGATIVE_INFINITY
        var sx = 0f
        var sz = 0f
        var n = 0
        for (i in only) {
            if (rest[3 * i + 1] < highest - 0.07f) continue
            x0 = min(x0, rest[3 * i]); x1 = max(x1, rest[3 * i])
            sx += rest[3 * i]; sz += rest[3 * i + 2]; n++
        }
        top[0] = if (n > 0) sx / n else 0f; top[1] = highest; top[2] = if (n > 0) sz / n else 0f
        width = if (n > 0) x1 - x0 else 0.15f
        high = highest

        // A ring round the head where a hat sits: 6.5 cm below the top on a head 17 cm wide.
        val level = highest - 0.065f * (width / 0.168f)
        var ax = Float.POSITIVE_INFINITY
        var bx = Float.NEGATIVE_INFINITY
        var az = Float.POSITIVE_INFINITY
        var bz = Float.NEGATIVE_INFINITY
        c = 0
        for (i in spans.indices) {
            if (abs(rest[3 * i + 1] - level) <= 0.008f && weight(i, c) >= 0.9f) {
                ax = min(ax, rest[3 * i]); bx = max(bx, rest[3 * i])
                az = min(az, rest[3 * i + 2]); bz = max(bz, rest[3 * i + 2])
            }
            c += spans[i]
        }
        if (ax < bx && az < bz) {
            brim[0] = (ax + bx) / 2; brim[1] = level; brim[2] = (az + bz) / 2
            halfX = (bx - ax) / 2; halfZ = (bz - az) / 2
        } else {
            brim[0] = top[0]; brim[1] = level; brim[2] = top[2]
        }

        low = level - 0.06f * (width / 0.168f)
        c = 0
        for (i in spans.indices) {
            val y = rest[3 * i + 1]
            if (y >= low && weight(i, c) >= 0.5f) {
                val dx = rest[3 * i] - brim[0]
                val dz = rest[3 * i + 2] - brim[2]
                val row = min(ROWS - 1, floor((y - low) / (highest - low) * ROWS).toInt())
                val angle = (atan2(dz, dx) + 2 * PI.toFloat()) % (2 * PI.toFloat())
                val col = floor(angle / (2 * PI.toFloat()) * COLS).toInt() % COLS
                val k = row * COLS + col
                shape[k] = max(shape[k], hypot(dx, dz))
            }
            c += spans[i]
        }
        // Directions without a vertex take their neighbours, then each takes the most of itself and its
        // neighbours, and each height at least what is above it, so the outline is round and has no dents.
        for (row in 0..<ROWS) {
            val at = row * COLS
            var pass = 0
            while (pass++ < COLS && (0..<COLS).any { shape[at + it] == 0f } && (0..<COLS).any { shape[at + it] > 0f }) {
                val copy = shape.copyOfRange(at, at + COLS)
                for (col in 0..<COLS) if (copy[col] == 0f) shape[at + col] = max(copy[(col + 1) % COLS], copy[(col + COLS - 1) % COLS])
            }
            val copy = shape.copyOfRange(at, at + COLS)
            for (col in 0..<COLS) shape[at + col] = max(copy[col], max(copy[(col + 1) % COLS], copy[(col + COLS - 1) % COLS]))
        }
        for (row in ROWS - 2 downTo 0) for (col in 0..<COLS) {
            val k = row * COLS + col
            shape[k] = max(shape[k], shape[k + COLS])
        }
    }

    /** How far out the head reaches at height [y] above the brim's middle, in the direction [angle] (0 is +x, π/2 is +z). */
    fun reach(y: Float, angle: Float): Float {
        val f = (y + brim[1] - low) / (high - low) * ROWS - 0.5f
        if (f > ROWS - 0.5f) return 0f
        val a = ((angle / (2 * PI.toFloat()) * COLS) % COLS + COLS) % COLS - 0.5f
        val r0 = floor(f).toInt().coerceIn(0, ROWS - 1)
        val r1 = min(ROWS - 1, r0 + 1)
        val tr = (f - r0).coerceIn(0f, 1f)
        val c0 = (floor(a).toInt() + COLS) % COLS
        val c1 = (c0 + 1) % COLS
        val tc = a - floor(a)
        fun row(r: Int) = shape[r * COLS + c0] * (1 - tc) + shape[r * COLS + c1] * tc
        return row(r0) * (1 - tr) + row(r1) * tr
    }

    private companion object {
        const val ROWS = 24
        const val COLS = 48
    }
}

/** One part of a hat: its triangles, in the axes of the rest pose with the brim's middle at the origin, and its picture. */
internal class HatPart(val points: FloatArray, val uvs: FloatArray, val indices: IntArray, val picture: Bitmap, val rough: Float) {
    val normals = FloatArray(points.size).also { n ->
        for (t in indices.indices step 3) {
            val (a, b, c) = Triple(3 * indices[t], 3 * indices[t + 1], 3 * indices[t + 2])
            val ux = points[b] - points[a]; val uy = points[b + 1] - points[a + 1]; val uz = points[b + 2] - points[a + 2]
            val vx = points[c] - points[a]; val vy = points[c + 1] - points[a + 1]; val vz = points[c + 2] - points[a + 2]
            val x = uy * vz - uz * vy
            val y = uz * vx - ux * vz
            val z = ux * vy - uy * vx
            for (k in listOf(a, b, c)) { n[k] += x; n[k + 1] += y; n[k + 2] += z }
        }
        for (i in n.indices step 3) {
            val l = sqrt(n[i] * n[i] + n[i + 1] * n[i + 1] + n[i + 2] * n[i + 2]).takeIf { it > 0 } ?: 1f
            n[i] /= l; n[i + 1] /= l; n[i + 2] /= l
        }
    }
}

/** Makes the hats, on the thread that loads the clip. */
internal object Hats {
    private const val ORANGE = 0xfff26f21.toInt()
    private const val BLACK = 0xff17181b.toInt()
    private const val GREY = 0xff8a8d92.toInt()
    private const val TAU = (2 * PI).toFloat()

    fun build(kind: ExerciseHat, head: Head, crest: Bitmap?): List<HatPart> = when (kind) {
        ExerciseHat.SANTA -> santa(head)
        ExerciseHat.BSJ -> beanie(head, crest)
    }

    /** A grid of [rows] + 1 by [cols] + 1 points, joined into triangles. */
    private class Grid(val rows: Int, val cols: Int) {
        val points = FloatArray(3 * (rows + 1) * (cols + 1))
        val uvs = FloatArray(2 * (rows + 1) * (cols + 1))
        fun set(i: Int, j: Int, x: Float, y: Float, z: Float, u: Float, v: Float) {
            val k = i * (cols + 1) + j
            points[3 * k] = x; points[3 * k + 1] = y; points[3 * k + 2] = z
            uvs[2 * k] = u; uvs[2 * k + 1] = v
        }
        fun indices() = IntArray(6 * rows * cols).also { out ->
            var at = 0
            for (i in 0..<rows) for (j in 0..<cols) {
                val k = i * (cols + 1) + j
                for (n in intArrayOf(k, k + cols + 1, k + 1, k + 1, k + cols + 1, k + cols + 2)) out[at++] = n
            }
        }
        fun part(picture: Bitmap, rough: Float) = HatPart(points, uvs, indices(), picture, rough)
    }

    private fun plain(color: Int) = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }

    private fun sphere(radius: Float, centre: FloatArray, rows: Int, cols: Int, bump: (FloatArray) -> Float = { 0f }) = Grid(rows, cols).apply {
        val d = FloatArray(3)
        for (i in 0..rows) for (j in 0..cols) {
            val down = PI.toFloat() * i / rows
            val around = TAU * j / cols
            d[0] = sin(down) * sin(around); d[1] = cos(down); d[2] = sin(down) * cos(around)
            val r = radius * (1 + bump(d))
            set(i, j, centre[0] + r * d[0], centre[1] + r * d[1], centre[2] + r * d[2], j.toFloat() / cols, i.toFloat() / rows)
        }
    }

    // --- Santa: a white fur brim round the head at the forehead, a red cone that leaves the brim square and bends back, a pompom.

    private fun santa(head: Head): List<HatPart> {
        val white = plain(0xfff6f4ef.toInt())
        val red = plain(0xffc8102e.toInt())
        val tube = 0.2f * head.halfX
        val brim = Grid(14, 56).apply {
            for (i in 0..14) for (j in 0..56) {
                val v = TAU * i / 14
                val u = TAU * j / 56
                val out = tube * cos(v)
                set(i, j, cos(u) * (head.halfX + 0.6f * tube + out), -tube * sin(v), sin(u) * (head.halfZ + 0.6f * tube + out), 0f, 0f)
            }
        }
        val r = head.halfX + 0.4f * tube
        val height = 2.9f * head.halfX
        val back = 1.5f * head.halfX
        val depth = (head.halfZ + 0.4f * tube) / r
        val lift = 0.3f * tube
        // A curve from the brim straight up, then back: a, b, c of a quadratic Bézier in the y-z plane.
        fun point(t: Float) = floatArrayOf(0f, 2 * (1 - t) * t * 0.75f * height + t * t * height + lift, -t * t * back)
        fun tangent(t: Float): FloatArray {
            val y = 2 * (1 - t) * 0.75f * height + 2 * t * 0.25f * height
            val z = -2 * t * back
            val l = hypot(y, z)
            return floatArrayOf(0f, y / l, z / l)
        }
        val cone = Grid(24, 32).apply {
            for (i in 0..24) {
                val t = i / 24f
                val c = point(t)
                val tg = tangent(t)
                // side is +x, so front = side × tangent = (0, -tz, ty).
                val fy = -tg[2]
                val fz = tg[1]
                val size = r * max(0.06f, (1 - t).pow(0.9f))
                for (j in 0..32) {
                    val a = TAU * j / 32
                    set(i, j, size * cos(a), c[1] + size * depth * sin(a) * fy, c[2] + size * depth * sin(a) * fz, 0f, 0f)
                }
            }
        }
        val ball = sphere(0.34f * head.halfX, point(1f), 14, 20)
        return listOf(brim.part(white, 1f), cone.part(red, 0.85f), ball.part(white, 1f))
    }

    // --- BSJ: a black knit beanie with a folded cuff, orange stripes with a grey gap, a flecked bobble, the crest on the cuff.

    private fun beanie(head: Head, crest: Bitmap?): List<HatPart> {
        val m = head.width / 0.168f
        val top = head.high - head.brim[1]
        val cuffBottom = -0.04f * m
        val cuffTop = 0.035f * m
        val crownTop = top + 0.065f * m
        val around = 64
        val cuff = 0.013f * m
        // Enough rings on the cuff to follow the head, so the crest can lie on it.
        val rings = listOf(cuffBottom to 0.007f * m) +
            (0..10).map { cuffBottom + 0.004f * m + it / 10f * (cuffTop - cuffBottom - 0.008f * m) to cuff } +
            listOf(cuffTop to 0.011f * m, cuffTop + 0.002f * m to 0.01f * m)
        fun reach(y: Float, gap: Float, angle: Float) = head.reach(min(y, top - 0.004f * m), angle) + gap
        val steps = 28
        val knit = Grid(rings.size + steps - 1, around)
        fun put(i: Int, j: Int, r: Float, y: Float) {
            val angle = TAU * j / around
            // The crown leans a little back, the way the knit settles on a worn beanie.
            val t = max(0f, (y - cuffTop) / (crownTop - cuffTop))
            knit.set(i, j, cos(angle) * r, y, sin(angle) * r - 0.018f * m * t * t, 6f * j / around, 1 - (y - cuffBottom) / (crownTop - cuffBottom))
        }
        rings.forEachIndexed { i, (y, gap) -> for (j in 0..around) put(i, j, reach(y, gap, TAU * j / around), y) }
        // The crown: a stretched tube as wide as the top of the cuff, rounding over in a full dome, clear of the skin.
        val (startY, startGap) = rings.last()
        for (i in 1..steps) {
            val theta = i.toFloat() / steps * (PI.toFloat() / 2)
            val out = cos(theta).coerceAtLeast(0f).pow(2f / 3)
            val up = sin(theta).pow(2f / 3)
            val y = startY + (crownTop - startY) * up
            for (j in 0..around) {
                val angle = TAU * j / around
                val r = if (i == steps) 0f else max(reach(startY, startGap, angle) * out, head.reach(y, angle) + 0.006f * m)
                put(rings.size - 1 + i, j, r, y)
            }
        }
        val parts = mutableListOf(knit.part(stripes((cuffTop - cuffBottom) / (crownTop - cuffBottom)), 0.95f))

        if (crest != null) {
            // Lying on the front of the cuff, following its curve both ways, a hair outside the knit.
            val tall = (cuffTop - cuffBottom) * 0.86f
            val middle = (cuffTop + cuffBottom) / 2
            fun onCuff(y: Float, angle: Float) = reach(y, cuff, angle) + 0.0008f * m
            val span = tall / onCuff(middle, PI.toFloat() / 2)
            val cols = 16
            val rows = 10
            val badge = Grid(rows, cols).apply {
                for (r in 0..rows) for (c in 0..cols) {
                    val y = middle + (r.toFloat() / rows - 0.5f) * tall
                    val angle = PI.toFloat() / 2 + span * (0.5f - c.toFloat() / cols)
                    val out = onCuff(y, angle)
                    // Pictures run from the top down.
                    set(r, c, cos(angle) * out, y, sin(angle) * out, c.toFloat() / cols, 1f - r.toFloat() / rows)
                }
            }
            parts += badge.part(crest, 0.7f)
        }

        val radius = 0.036f * m
        val bobble = sphere(radius, floatArrayOf(0f, crownTop + 0.02f * m, -0.018f * m), 32, 48) { d ->
            0.06f * sin(17 * d[0] + 3) * sin(19 * d[1] + 1) * sin(23 * d[2] + 2) + 0.04f * sin(41 * d[0] * d[1] + 31 * d[2])
        }
        parts += bobble.part(fluff(), 1f)
        return parts
    }

    /** Black knit with orange stripes on the crown, the second pair split by grey, from the bottom of the cuff up. The cuff ends at [cuff]. */
    private fun stripes(cuff: Float): Bitmap {
        val bitmap = Bitmap.createBitmap(64, 256, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(BLACK)
        val paint = Paint()
        val crown = 1 - cuff
        // The picture is drawn the way up it is seen: v = 0 at its top is the top of the crown.
        for ((a, b, colour) in listOf(Triple(0.08f, 0.2f, ORANGE), Triple(0.2f, 0.25f, GREY), Triple(0.25f, 0.37f, ORANGE), Triple(0.47f, 0.59f, ORANGE))) {
            val from = cuff + a * crown
            val to = cuff + b * crown
            paint.color = colour
            canvas.drawRect(0f, 256 * (1 - to), 64f, 256 * (1 - from), paint)
        }
        paint.color = Color.argb(13, 255, 255, 255)
        for (x in 0..<64 step 4) canvas.drawRect(x.toFloat(), 0f, x + 1f, 256f, paint)
        return bitmap
    }

    /** Orange, grey and black flecks, for the bobble. */
    private fun fluff(): Bitmap {
        val bitmap = Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(ORANGE)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        var seed = 7L
        fun random(): Float { seed = seed * 16807 % 2147483647; return seed / 2147483647f }
        val colours = intArrayOf(ORANGE, 0xffd8601b.toInt(), GREY, 0xffb9bcc0.toInt(), BLACK, 0xff2a2b2e.toInt())
        repeat(2200) {
            paint.color = colours[(random() * colours.size).toInt().coerceAtMost(colours.size - 1)]
            val x = 256 * random()
            val y = 256 * random()
            val w = 3 + 7 * random()
            val h = 2 + 3 * random()
            canvas.save()
            canvas.rotate(6 * random() * 180 / PI.toFloat(), x, y)
            canvas.drawOval(RectF(x - w, y - h, x + w, y + h), paint)
            canvas.restore()
        }
        return bitmap
    }
}

/** A hat part on the graphics card. */
internal class HatMesh(part: HatPart) {
    private val count = part.indices.size
    private val buffers = IntArray(4)
    private val shape = vertexArray {
        listOf(part.points to 3, part.normals to 3, part.uvs to 2).forEachIndexed { i, (data, size) ->
            buffers[i] = buffer(GL_ARRAY_BUFFER, direct(data), 4 * data.size)
            glVertexAttribPointer(i, size, GL_FLOAT, false, 0, 0)
            glEnableVertexAttribArray(i)
        }
        buffers[3] = buffer(GL_ELEMENT_ARRAY_BUFFER, shorts(part.indices), 2 * part.indices.size)
    }
    private val texture = IntArray(1).also {
        glGenTextures(1, it, 0)
        glBindTexture(GL_TEXTURE_2D, it[0])
        GLUtils.texImage2D(GL_TEXTURE_2D, 0, part.picture, 0)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR_MIPMAP_LINEAR)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_REPEAT)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE)
        glGenerateMipmap(GL_TEXTURE_2D)
    }[0]
    private val rough = part.rough

    fun draw(program: Program, place: Place) {
        glUniform3fv(program["uMove"], 1, place.move, 0)
        glUniform4f(program["uTurn"], place.turn.x, place.turn.y, place.turn.z, place.turn.w)
        glUniform3fv(program["uScale"], 1, place.scale, 0)
        glUniform1f(program["uRough"], rough)
        program.texture("uMap", 0, texture)
        glBindVertexArray(shape)
        glDrawElements(GL_TRIANGLES, count, GL_UNSIGNED_SHORT, 0)
    }

    fun release() {
        glDeleteBuffers(4, buffers, 0)
        glDeleteVertexArrays(1, intArrayOf(shape), 0)
        glDeleteTextures(1, intArrayOf(texture), 0)
    }
}
