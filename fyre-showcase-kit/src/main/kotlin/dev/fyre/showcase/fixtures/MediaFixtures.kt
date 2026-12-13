package dev.fyre.showcase.fixtures

import dev.fyre.bridge.FyreImageFetchResponse
import dev.fyre.bridge.FyreImageResourceFetcher
import dev.fyre.jetpack.core.DefaultFyreImageFetcher
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.CRC32
import java.util.zip.Deflater
import kotlin.math.exp
import kotlin.math.sin

/**
 * Deterministic showcase [FyreImageResourceFetcher] generating crisp, valid procedural PNG
 * bitmaps in pure JVM memory for `https://images.fyre.local/aurora.png`, `sunset.png`, and
 * `emerald.png`, throwing HTTP 404 for `https://images.fyre.local/broken.png`, and delegating
 * arbitrary external `http`/`https` URLs to [DefaultFyreImageFetcher].
 */
class ShowcaseImageResourceFetcher(
    private val fallback: FyreImageResourceFetcher = DefaultFyreImageFetcher(),
) : FyreImageResourceFetcher {

    private val generatedCache = ConcurrentHashMap<String, ByteArray>()

    override suspend fun fetchImageData(url: String, maxBytes: Int): FyreImageFetchResponse {
        val lower = url.lowercase()
        if (lower.startsWith("https://images.fyre.local/")) {
            val fileName = lower.substringAfter("https://images.fyre.local/").substringBefore('?')
            val palette = when (fileName) {
                "aurora.png" -> Palette.AURORA
                "sunset.png" -> Palette.SUNSET
                "emerald.png" -> Palette.EMERALD
                "broken.png" -> throw IllegalStateException("HTTP 404 Not Found while fetching image $url")
                else -> throw IllegalStateException("HTTP 404 Unknown local showcase image '$url'")
            }
            val bytes = generatedCache.computeIfAbsent(fileName) {
                encodeProceduralPng(width = IMAGE_WIDTH, height = IMAGE_HEIGHT, palette = palette)
            }
            if (bytes.size > maxBytes) {
                throw IllegalStateException("Generated showcase PNG exceeds maxBytes ($maxBytes).")
            }
            return FyreImageFetchResponse(
                data = bytes,
                mimeType = "image/png",
                statusCode = 200,
            )
        }
        return fallback.fetchImageData(url, maxBytes)
    }

    private enum class Palette {
        AURORA,
        SUNSET,
        EMERALD,
    }

    companion object {
        const val AURORA_URL: String = "https://images.fyre.local/aurora.png"
        const val SUNSET_URL: String = "https://images.fyre.local/sunset.png"
        const val EMERALD_URL: String = "https://images.fyre.local/emerald.png"
        const val BROKEN_URL: String = "https://images.fyre.local/broken.png"

        private const val IMAGE_WIDTH: Int = 240
        private const val IMAGE_HEIGHT: Int = 140

        private fun encodeProceduralPng(width: Int, height: Int, palette: Palette): ByteArray {
            val rawScanlines = ByteArray(height * (1 + width * 3))
            var offset = 0
            for (y in 0 until height) {
                rawScanlines[offset++] = 0 // PNG filter type 0 (None)
                val ny = y.toDouble() / (height - 1).coerceAtLeast(1)
                for (x in 0 until width) {
                    val nx = x.toDouble() / (width - 1).coerceAtLeast(1)
                    val (r, g, b) = samplePixel(nx, ny, palette)
                    rawScanlines[offset++] = r.coerceIn(0, 255).toByte()
                    rawScanlines[offset++] = g.coerceIn(0, 255).toByte()
                    rawScanlines[offset++] = b.coerceIn(0, 255).toByte()
                }
            }

            val compressed = deflateZlib(rawScanlines)
            val pngOut = ByteArrayOutputStream(compressed.size + 128)
            // Standard 8-byte PNG signature
            pngOut.write(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A))

            // IHDR chunk (8-bit RGB)
            val ihdr = ByteArrayOutputStream(13)
            DataOutputStream(ihdr).use { dos ->
                dos.writeInt(width)
                dos.writeInt(height)
                dos.writeByte(8) // bit depth
                dos.writeByte(2) // color type 2 = Truecolor RGB
                dos.writeByte(0) // compression method
                dos.writeByte(0) // filter method
                dos.writeByte(0) // interlace method
            }
            writeChunk(pngOut, "IHDR", ihdr.toByteArray())
            writeChunk(pngOut, "IDAT", compressed)
            writeChunk(pngOut, "IEND", ByteArray(0))
            return pngOut.toByteArray()
        }

        private fun samplePixel(nx: Double, ny: Double, palette: Palette): Triple<Int, Int, Int> {
            return when (palette) {
                Palette.AURORA -> {
                    // Deep indigo sky -> glowing cyan/emerald northern-lights wave ribbon
                    val waveCenter = 0.42 + 0.14 * sin(nx * Math.PI * 2.4)
                    val band = exp(-((ny - waveCenter) * (ny - waveCenter)) / 0.035)
                    val glowOrb = exp(-((nx - 0.72) * (nx - 0.72) + (ny - 0.28) * (ny - 0.28)) / 0.05)
                    val r = (24.0 + 34.0 * (1.0 - ny) + 95.0 * glowOrb + 20.0 * band).toInt()
                    val g = (26.0 + 55.0 * (1.0 - ny) + 195.0 * band + 65.0 * glowOrb).toInt()
                    val b = (76.0 + 90.0 * (1.0 - ny) + 135.0 * band + 145.0 * glowOrb).toInt()
                    Triple(r, g, b)
                }

                Palette.SUNSET -> {
                    // Crimson twilight -> rose horizon -> radiant amber sun disc
                    val dx = (nx - 0.5) * 1.7
                    val dy = ny - 0.46
                    val sun = exp(-(dx * dx + dy * dy) / 0.032)
                    val horizon = exp(-((ny - 0.62) * (ny - 0.62)) / 0.045)
                    val r = (108.0 + 115.0 * ny + 125.0 * sun + 40.0 * horizon).toInt()
                    val g = (24.0 + 95.0 * horizon + 185.0 * sun + 30.0 * nx).toInt()
                    val b = (62.0 + 48.0 * (1.0 - ny) + 65.0 * sun).toInt()
                    Triple(r, g, b)
                }

                Palette.EMERALD -> {
                    // Deep forest pine -> vivid emerald ridge waves -> mint mist
                    val ridge1 = 0.54 + 0.09 * sin(nx * Math.PI * 3.0 + 0.6)
                    val ridge2 = 0.72 + 0.07 * sin(nx * Math.PI * 2.2 + 2.1)
                    val mist = exp(-((ny - 0.26) * (ny - 0.26)) / 0.06)
                    val layerBoost = when {
                        ny > ridge2 -> -28.0
                        ny > ridge1 -> 8.0
                        else -> 38.0
                    }
                    val r = (10.0 + 42.0 * mist + (layerBoost * 0.4).coerceAtLeast(0.0)).toInt()
                    val g = (78.0 + 115.0 * mist + 48.0 * (1.0 - ny) + layerBoost).toInt()
                    val b = (62.0 + 90.0 * mist + 36.0 * nx + layerBoost * 0.6).toInt()
                    Triple(r, g, b)
                }
            }
        }

        private fun deflateZlib(input: ByteArray): ByteArray {
            val deflater = Deflater(Deflater.DEFAULT_COMPRESSION)
            deflater.setInput(input)
            deflater.finish()
            val out = ByteArrayOutputStream(input.size / 2)
            val buffer = ByteArray(4096)
            while (!deflater.finished()) {
                val count = deflater.deflate(buffer)
                if (count > 0) out.write(buffer, 0, count)
            }
            deflater.end()
            return out.toByteArray()
        }

        private fun writeChunk(out: ByteArrayOutputStream, type: String, data: ByteArray) {
            val typeBytes = type.toByteArray(Charsets.US_ASCII)
            val crc = CRC32().apply {
                update(typeBytes)
                update(data)
            }
            val dos = DataOutputStream(out)
            dos.writeInt(data.size)
            dos.write(typeBytes)
            dos.write(data)
            dos.writeInt(crc.value.toInt())
        }
    }
}

/**
 * Screen 12: Images, Icons & AsyncImage (`/media`) featuring a live deterministic `<AsyncImage>`
 * switcher (`loading`, `success`, and `error` template slots), `ContentScale` comparison
 * (`Crop`, `Fit`, `FillBounds`), and a 24-icon Material Icons gallery across 4 categories.
 */
object MediaFixtures {

    private data class IconGalleryCategory(
        val title: String,
        val badgeBg: String,
        val tintHex: String,
        val icons: List<String>,
    )

    private val iconCategories: List<IconGalleryCategory> = listOf(
        IconGalleryCategory(
            title = "Navigation & Actions",
            badgeBg = "#dbeafe",
            tintHex = "#2563eb",
            icons = listOf("Home", "Search", "Settings", "Refresh", "Share", "Menu"),
        ),
        IconGalleryCategory(
            title = "Communication & Alerts",
            badgeBg = "#fce7f3",
            tintHex = "#db2777",
            icons = listOf("Notifications", "Email", "Send", "Favorite", "Star", "Info"),
        ),
        IconGalleryCategory(
            title = "Media & Devices",
            badgeBg = "#ffedd5",
            tintHex = "#ea580c",
            icons = listOf("Image", "PhoneAndroid", "Tablet", "Watch", "Tv", "Cloud"),
        ),
        IconGalleryCategory(
            title = "Developer & Status",
            badgeBg = "#d1fae5",
            tintHex = "#059669",
            icons = listOf("Bolt", "Code", "Brush", "Layers", "CheckCircle", "Warning"),
        ),
    )

    val imagesAndMediaVML: String = buildString {
        appendLine("<!doctype jetpack+vml>")
        appendLine("<vml>")
        appendLine("    <head>")
        appendLine("        <title>Images, Icons &amp; AsyncImage</title>")
        appendLine("    </head>")
        appendLine("    <body>")
        appendLine("""        <Column spacing="16.dp" style="fillMaxSize().verticalScroll().padding(16.dp)">""")

        // Header
        appendLine("""            <Column spacing="6.dp" style="fillMaxWidth()">""")
        appendLine("""                <Row spacing="10.dp" verticalAlignment="CenterVertically">""")
        appendLine("""                    <Icon name="Image" tint="#ea580c" contentDescription="Media" />""")
        appendLine("""                    <Text textStyle="headlineSmall" fontWeight="Bold">Images, Icons &amp; AsyncImage</Text>""")
        appendLine("""                </Row>""")
        appendLine("""                <Text textStyle="bodyMedium" color="#64748b">Deterministic procedural PNG bitmaps via ShowcaseImageResourceFetcher, live AsyncImage loading/success/error slots, ContentScale modes, and 24 Material Icons.</Text>""")
        appendLine("""            </Column>""")

        // 1. Live AsyncImage Switcher
        appendLine("""            <ElevatedCard style="fillMaxWidth()">""")
        appendLine("""                <Column spacing="12.dp" style="fillMaxWidth().padding(16.dp)">""")
        appendLine("""                    <Row horizontalArrangement="SpaceBetween" verticalAlignment="CenterVertically" style="fillMaxWidth()">""")
        appendLine("""                        <Text textStyle="titleMedium" fontWeight="Bold">Live AsyncImage Switcher</Text>""")
        appendLine("""                        <Surface color="#ffedd5" shape="CircleShape">""")
        appendLine("""                            <Text id="media-async-badge" textStyle="labelSmall" fontWeight="Bold" color="#c2410c" style="padding(horizontal = 10.dp, vertical = 4.dp)">aurora.png</Text>""")
        appendLine("""                        </Surface>""")
        appendLine("""                    </Row>""")
        appendLine("""                    <FlowRow spacing="8.dp" verticalSpacing="8.dp">""")
        appendLine("""                        <Button id="btn-media-aurora">Aurora</Button>""")
        appendLine("""                        <FilledTonalButton id="btn-media-sunset">Sunset</FilledTonalButton>""")
        appendLine("""                        <FilledTonalButton id="btn-media-emerald">Emerald</FilledTonalButton>""")
        appendLine("""                        <OutlinedButton id="btn-media-broken">Broken 404</OutlinedButton>""")
        appendLine("""                    </FlowRow>""")
        appendLine("""                    <AsyncImage id="media-async-preview" src="${ShowcaseImageResourceFetcher.AURORA_URL}" contentDescription="Live showcase procedural PNG" contentScale="Crop" style="fillMaxWidth().height(176.dp).clip(RoundedCornerShape(16.dp))">""")
        appendLine("""                        <Box template="loading" contentAlignment="Center" style="fillMaxWidth().height(176.dp).background(#eef2ff, RoundedCornerShape(16.dp))">""")
        appendLine("""                            <Column spacing="8.dp" horizontalAlignment="CenterHorizontally">""")
        appendLine("""                                <CircularProgressIndicator color="#4f46e5" strokeWidth="3.dp" style="size(28.dp)" />""")
        appendLine("""                                <Text textStyle="labelMedium" color="#4338ca">Loading procedural PNG…</Text>""")
        appendLine("""                            </Column>""")
        appendLine("""                        </Box>""")
        appendLine("""                        <Box template="error" contentAlignment="Center" style="fillMaxWidth().height(176.dp).background(#fef2f2, RoundedCornerShape(16.dp)).border(1.dp, #fecaca, RoundedCornerShape(16.dp))">""")
        appendLine("""                            <Column spacing="6.dp" horizontalAlignment="CenterHorizontally" style="padding(16.dp)">""")
        appendLine("""                                <Icon name="ErrorOutline" tint="#dc2626" contentDescription="Image failed" style="size(36.dp)" />""")
        appendLine("""                                <Text textStyle="titleSmall" fontWeight="Bold" color="#991b1b">HTTP 404 · Graceful Error Slot</Text>""")
        appendLine("""                                <Text textStyle="bodySmall" color="#b91c1c" textAlign="Center">template="error" catches failed bitmap loads cleanly without crashing Compose.</Text>""")
        appendLine("""                            </Column>""")
        appendLine("""                        </Box>""")
        appendLine("""                    </AsyncImage>""")
        appendLine("""                    <Text id="media-async-status" fontFamily="Monospace" textStyle="bodySmall" color="#64748b">src: ${ShowcaseImageResourceFetcher.AURORA_URL}</Text>""")
        appendLine("""                </Column>""")
        appendLine("""            </ElevatedCard>""")

        // 2. ContentScale Comparison
        appendLine("""            <OutlinedCard style="fillMaxWidth()">""")
        appendLine("""                <Column spacing="12.dp" style="fillMaxWidth().padding(16.dp)">""")
        appendLine("""                    <Text textStyle="titleMedium" fontWeight="Bold">ContentScale Comparison</Text>""")
        appendLine("""                    <Text textStyle="bodySmall" color="#64748b">Same 240×140 landscape bitmap rendered inside fixed 110dp boxes using Crop, Fit, and FillBounds.</Text>""")
        appendLine("""                    <Row spacing="10.dp" style="fillMaxWidth()">""")
        appendLine("""                        <Column spacing="6.dp" horizontalAlignment="CenterHorizontally" style="weight(1f)">""")
        appendLine("""                            <Box style="fillMaxWidth().height(110.dp).background(#f1f5f9, RoundedCornerShape(12.dp)).clip(RoundedCornerShape(12.dp))">""")
        appendLine("""                                <AsyncImage id="media-scale-crop" src="${ShowcaseImageResourceFetcher.SUNSET_URL}" contentDescription="ContentScale Crop" contentScale="Crop" style="fillMaxSize()" />""")
        appendLine("""                            </Box>""")
        appendLine("""                            <Text textStyle="labelMedium" fontWeight="Bold">Crop</Text>""")
        appendLine("""                            <Text textStyle="labelSmall" color="#64748b">Fills &amp; clips</Text>""")
        appendLine("""                        </Column>""")
        appendLine("""                        <Column spacing="6.dp" horizontalAlignment="CenterHorizontally" style="weight(1f)">""")
        appendLine("""                            <Box style="fillMaxWidth().height(110.dp).background(#f1f5f9, RoundedCornerShape(12.dp)).clip(RoundedCornerShape(12.dp))">""")
        appendLine("""                                <AsyncImage id="media-scale-fit" src="${ShowcaseImageResourceFetcher.SUNSET_URL}" contentDescription="ContentScale Fit" contentScale="Fit" style="fillMaxSize()" />""")
        appendLine("""                            </Box>""")
        appendLine("""                            <Text textStyle="labelMedium" fontWeight="Bold">Fit</Text>""")
        appendLine("""                            <Text textStyle="labelSmall" color="#64748b">Letterboxed</Text>""")
        appendLine("""                        </Column>""")
        appendLine("""                        <Column spacing="6.dp" horizontalAlignment="CenterHorizontally" style="weight(1f)">""")
        appendLine("""                            <Box style="fillMaxWidth().height(110.dp).background(#f1f5f9, RoundedCornerShape(12.dp)).clip(RoundedCornerShape(12.dp))">""")
        appendLine("""                                <AsyncImage id="media-scale-fillbounds" src="${ShowcaseImageResourceFetcher.SUNSET_URL}" contentDescription="ContentScale FillBounds" contentScale="FillBounds" style="fillMaxSize()" />""")
        appendLine("""                            </Box>""")
        appendLine("""                            <Text textStyle="labelMedium" fontWeight="Bold">FillBounds</Text>""")
        appendLine("""                            <Text textStyle="labelSmall" color="#64748b">Stretched</Text>""")
        appendLine("""                        </Column>""")
        appendLine("""                    </Row>""")
        appendLine("""                </Column>""")
        appendLine("""            </OutlinedCard>""")

        // 3. Material Icons Gallery (24 icons across 4 categories)
        appendLine("""            <ElevatedCard style="fillMaxWidth()">""")
        appendLine("""                <Column spacing="14.dp" style="fillMaxWidth().padding(16.dp)">""")
        appendLine("""                    <Row horizontalArrangement="SpaceBetween" verticalAlignment="CenterVertically" style="fillMaxWidth()">""")
        appendLine("""                        <Text textStyle="titleMedium" fontWeight="Bold">Material Icons Gallery</Text>""")
        appendLine("""                        <Surface color="#f1f5f9" shape="CircleShape">""")
        appendLine("""                            <Text textStyle="labelSmall" fontWeight="Bold" color="#475569" style="padding(horizontal = 10.dp, vertical = 4.dp)">24 Icons · 4 Categories</Text>""")
        appendLine("""                        </Surface>""")
        appendLine("""                    </Row>""")
        for ((index, category) in iconCategories.withIndex()) {
            if (index > 0) {
                appendLine("""                    <HorizontalDivider />""")
            }
            appendLine("""                    <Column spacing="8.dp" style="fillMaxWidth()">""")
            appendLine("""                        <Text textStyle="labelLarge" fontWeight="SemiBold" color="${category.tintHex}">${ShowcaseFixtures.xmlEscape(category.title)}</Text>""")
            appendLine("""                        <FlowRow spacing="10.dp" verticalSpacing="10.dp" style="fillMaxWidth()">""")
            for (iconName in category.icons) {
                appendLine("""                            <Surface color="${category.badgeBg}" shape="RoundedCornerShape(12.dp)">""")
                appendLine("""                                <Row spacing="6.dp" verticalAlignment="CenterVertically" style="padding(horizontal = 10.dp, vertical = 8.dp)">""")
                appendLine("""                                    <Icon name="$iconName" tint="${category.tintHex}" contentDescription="$iconName" style="size(20.dp)" />""")
                appendLine("""                                    <Text textStyle="labelMedium" fontWeight="Medium" color="#1e293b">$iconName</Text>""")
                appendLine("""                                </Row>""")
                appendLine("""                            </Surface>""")
            }
            appendLine("""                        </FlowRow>""")
            appendLine("""                    </Column>""")
        }
        appendLine("""                </Column>""")
        appendLine("""            </ElevatedCard>""")

        appendLine("""        </Column>""")
        appendLine("    </body>")
        appendLine("</vml>")
    }.trimIndent()
}
