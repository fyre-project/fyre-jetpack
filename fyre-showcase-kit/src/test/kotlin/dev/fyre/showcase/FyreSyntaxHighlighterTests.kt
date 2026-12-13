package dev.fyre.showcase

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FyreSyntaxHighlighterTests {

    @Test
    fun highlightVmlProducesSpansForDoctypeTagsAttributesStringsAndComments() {
        val vml = """
            <!doctype jetpack+vml>
            <!-- Hero section -->
            <Column class="hero" spacing="12.dp">
                <Text id="title">Hello</Text>
            </Column>
        """.trimIndent()

        val light = FyreSyntaxHighlighter.highlightVML(vml, darkTheme = false)
        val dark = FyreSyntaxHighlighter.highlightVML(vml, darkTheme = true)

        assertEquals(vml, light.text)
        assertEquals(vml, dark.text)
        assertTrue("Expected VML syntax highlight spans", light.spanStyles.size >= 8)
        assertTrue("Expected dark VML syntax highlight spans", dark.spanStyles.size >= 8)
    }

    @Test
    fun highlightVssProducesSpansForAtRulesTokensHexNumbersAndModifiers() {
        val vss = """
            /* Theme tokens */
            @layer base {
                :root { --brand: #4f46e5; }
                Text.hero {
                    fontSize(24.sp);
                    padding(16.dp);
                    reset;
                }
            }
        """.trimIndent()

        val light = FyreSyntaxHighlighter.highlightVSS(vss, darkTheme = false)
        val dark = FyreSyntaxHighlighter.highlightVSS(vss, darkTheme = true)

        assertEquals(vss, light.text)
        assertEquals(vss, dark.text)
        assertTrue("Expected VSS syntax highlight spans", light.spanStyles.size >= 10)
        assertTrue("Expected dark VSS syntax highlight spans", dark.spanStyles.size >= 10)
    }

    @Test
    fun filterRoutesMatchesTitlePathSubtitleAndSection() {
        val all = ShowcaseRoute.entries
        assertEquals(all.size, FyreSyntaxHighlighter.filterRoutes(all, "").size)
        assertEquals(all.size, FyreSyntaxHighlighter.filterRoutes(all, "   ").size)

        val vssMatches = FyreSyntaxHighlighter.filterRoutes(all, "/vss")
        assertTrue(vssMatches.contains(ShowcaseRoute.VSS_STYLESHEETS))

        val animMatches = FyreSyntaxHighlighter.filterRoutes(all, "spring")
        assertTrue(animMatches.isEmpty() || animMatches.any { it == ShowcaseRoute.ANIMATIONS })

        val layoutMatches = FyreSyntaxHighlighter.filterRoutes(all, "Stacks")
        assertEquals(listOf(ShowcaseRoute.LAYOUT_AND_GRIDS), layoutMatches)
    }
}
