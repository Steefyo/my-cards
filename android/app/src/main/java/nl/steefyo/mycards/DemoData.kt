package nl.steefyo.mycards

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import nl.steefyo.mycards.core.CardDraft
import nl.steefyo.mycards.core.CodeFormat
import java.io.ByteArrayOutputStream

/**
 * Fictional sample cards, used to make the screenshots in the README.
 * Only ever added to an empty wallet.
 */
object DemoData {
    const val EXTRA_SEED = "demo_seed"
    const val EXTRA_ROUTE = "demo_route"

    private val ROUTE = Regex("""^(edit/-?\d+(\?(crop|color)=true)?|scan)$""")

    fun isAllowedRoute(route: String) = ROUTE.matches(route)

    suspend fun seedIfEmpty(context: Context) = withContext(Dispatchers.IO) {
        val wallet = context.wallet()
        if (wallet.listCards().isNotEmpty()) return@withContext

        fun draft(
            name: String,
            number: String,
            format: CodeFormat,
            color: Long,
            image: Bitmap? = null,
            showName: Boolean = true,
            favorite: Boolean = false,
            note: String = "",
            group: Long? = null,
        ): CardDraft {
            var bg: String? = null
            if (image != null) {
                val source = wallet.saveSourceImage(jpeg(image))
                bg = wallet.cropSource(source, 1f, 0.5f, 0.5f)
                wallet.discardBackground(source)
            }
            return CardDraft(
                name = name, number = number, format = format, backgroundColor = color.toUInt(),
                backgroundImage = bg,
                showName = showName, note = note, favorite = favorite, groupId = group,
            )
        }

        val food = wallet.addGroup("Food & drink").id
        val shops = wallet.addGroup("Shops").id
        val leisure = wallet.addGroup("Leisure").id

        listOf(
            draft("Corner Bakery", "4006381333931", CodeFormat.EAN13, 0xFFB5651D, sunset(), favorite = true, note = "Every 10th loaf free", group = food),
            draft("Page Turner Books", "9780201379624", CodeFormat.EAN13, 0xFF2E5E4E, group = shops),
            draft("Peak Fitness", "FIT-0042-7781", CodeFormat.CODE128, 0xFF212121, stripes(), group = leisure),
            draft("City Library", "LIB-55120", CodeFormat.CODE39, 0xFF1E3A5F, note = "PIN 4821", group = leisure),
            draft("Bean There Coffee", "https://example.org/member/4821", CodeFormat.QR, 0xFF6D4C41, favorite = true, group = food),
            draft("Green Thumb Garden", "5901234123457", CodeFormat.EAN13, 0xFF2E7D32, leaves(), group = shops),
        ).forEach { wallet.addCard(it) }
        Cards.changed(context)
    }

    /** For the cropper screenshot: a tall, screenshot-shaped sample image. */
    suspend fun prepareCropSource(context: Context) = withContext(Dispatchers.IO) {
        val (bmp, c) = canvas(1080, 2400)
        c.drawPaint(Paint().apply {
            shader = LinearGradient(0f, 0f, 1080f, 2400f, 0xFF1E3A5F.toInt(), 0xFF00897B.toInt(), Shader.TileMode.CLAMP)
        })
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.color = 0xFFFFB74D.toInt()
        c.drawCircle(540f, 900f, 260f, p)
        p.color = 0xFFFFFFFF.toInt()
        p.textSize = 110f
        p.textAlign = Paint.Align.CENTER
        p.isFakeBoldText = true
        c.drawText("SUNNY", 540f, 1340f, p)
        c.drawText("MARKET", 540f, 1470f, p)
        Drafts.pendingCropSource = runCatching { context.wallet().saveSourceImage(jpeg(bmp)) }.getOrNull()
    }

    private fun jpeg(bmp: Bitmap): ByteArray = ByteArrayOutputStream().use {
        bmp.compress(Bitmap.CompressFormat.JPEG, 90, it)
        it.toByteArray()
    }

    private fun canvas(w: Int = 1600, h: Int = 1000) = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).let { it to Canvas(it) }

    private fun sunset(): Bitmap {
        val (bmp, c) = canvas()
        c.drawPaint(Paint().apply {
            shader = LinearGradient(0f, 0f, 1600f, 1000f, 0xFFFFB74D.toInt(), 0xFFD84315.toInt(), Shader.TileMode.CLAMP)
        })
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x33FFFFFF }
        for (i in 0 until 6) c.drawCircle(1250f - i * 60f, 260f + i * 20f, 380f - i * 55f, p)
        return bmp
    }

    private fun stripes(): Bitmap {
        val (bmp, c) = canvas()
        c.drawColor(0xFF1B1B1F.toInt())
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = 70f }
        val colors = intArrayOf(0xFFFF5252.toInt(), 0xFFFFD740.toInt(), 0xFF40C4FF.toInt())
        for (i in -10 until 30) {
            p.color = colors[(i + 30) % 3]
            p.alpha = 150
            c.drawLine(i * 180f, 1000f, i * 180f + 1000f, 0f, p)
        }
        return bmp
    }

    private fun leaves(): Bitmap {
        val (bmp, c) = canvas()
        c.drawPaint(Paint().apply {
            shader = RadialGradient(400f, 300f, 1500f, 0xFFA5D6A7.toInt(), 0xFF1B5E20.toInt(), Shader.TileMode.CLAMP)
        })
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val rnd = java.util.Random(7)
        repeat(40) {
            p.color = if (rnd.nextBoolean()) 0x5566BB6A else 0x55C5E1A5
            val x = rnd.nextFloat() * 1600f
            val y = rnd.nextFloat() * 1000f
            val r = 60f + rnd.nextFloat() * 140f
            c.drawOval(x - r, y - r / 2, x + r, y + r / 2, p)
        }
        return bmp
    }
}
