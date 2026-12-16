package app.write.desktop

import app.write.ui.BrandIcons
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class BrandIconsTest {
    private fun load() = BrandIcons.load(javaClass.getResourceAsStream("/brand-icons.json.gz")!!.use { it.readBytes() })

    @Test fun `a saved website finds its logo, with nothing fetched`() {
        load()
        assertEquals("huggingface", BrandIcons.match(listOf("https://huggingface.co/login"))?.slug)
        assertEquals("huggingface", BrandIcons.match(listOf("hf.co"))?.slug)
        assertEquals("github", BrandIcons.match(listOf("github.com"))?.slug)
        assertEquals("google", BrandIcons.match(listOf("https://mail.google.com/mail/u/0"))?.slug)
        assertEquals("spotify", BrandIcons.match(listOf("https://www.spotify.co.uk/account"))?.slug)
        assertEquals("x", BrandIcons.match(listOf("twitter.com"))?.slug)
        assertNull(BrandIcons.match(listOf("mail.example.org")))
        assertNull(BrandIcons.match(listOf("not a url")))
    }

    @Test fun `hosts and names are read from messy urls`() {
        assertEquals("huggingface.co", BrandIcons.host("HTTPS://user@www.HuggingFace.co:443/x?y#z"))
        assertEquals("google", BrandIcons.name("mail.google.com"))
        assertEquals("bbc", BrandIcons.name("bbc.co.uk"))
        assertNull(BrandIcons.host("localhost"))
    }
}
