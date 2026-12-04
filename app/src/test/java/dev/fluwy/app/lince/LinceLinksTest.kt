package dev.fluwy.app.lince

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LinceLinksTest {
    @Test fun normalizeDropsTrackingFragmentsAndSlash() {
        assertEquals("https://site.com/blog?a=1&b=2", LinceLinks.normalize("https://SITE.com/blog/?utm_source=x&b=2&a=1#topo"))
        assertEquals("https://site.com/", LinceLinks.normalize("https://site.com"))
        assertEquals("http://site.com:8080/x", LinceLinks.normalize("http://site.com:8080/x"))
        assertNull(LinceLinks.normalize("mailto:a@b.com"))
        assertNull(LinceLinks.normalize("javascript:void(0)"))
    }

    @Test fun extractKeepsUniqueAbsoluteLinksAndSkipsBinaries() {
        val html = "<a href='/a'>A</a><a href='/a#x'></a><a href='https://o.com/b'>B</a><a href='/f.pdf.zip'>zip</a><a href='/img.png'>i</a><a href='/c' title='C'></a>"
        val links = LinceLinks.extract(html, "https://s.com/")
        assertEquals(listOf("https://s.com/a", "https://o.com/b", "https://s.com/c"), links.map { it.url })
        assertEquals("C", links[2].text)
    }

    @Test fun sameSite() {
        assertTrue(LinceLinks.sameSite("https://www.a.com/x", "https://a.com"))
        assertFalse(LinceLinks.sameSite("https://blog.a.com", "https://a.com"))
        assertTrue(LinceLinks.sameSite("https://blog.a.com", "https://a.com", subdomains = true))
        assertFalse(LinceLinks.sameSite("https://a.com.evil.net", "https://a.com", subdomains = true))
    }

    @Test fun sitemapAndIndex() {
        val sm = LinceLinks.parseSitemap("<urlset><url><loc>https://a.com/x/</loc></url><url><loc><![CDATA[https://a.com/y?b=1&amp;a=2]]></loc></url></urlset>")
        assertEquals(listOf("https://a.com/x", "https://a.com/y?a=2&b=1"), sm.urls)
        val idx = LinceLinks.parseSitemap("<sitemapindex><sitemap><loc>https://a.com/s1.xml</loc></sitemap></sitemapindex>")
        assertEquals(listOf("https://a.com/s1.xml"), idx.nested)
        assertTrue(idx.urls.isEmpty())
    }

    @Test fun robotsLongestRuleWins() {
        val r = LinceLinks.parseRobots("""
            User-agent: Googlebot
            Disallow: /
            User-agent: *
            Disallow: /admin
            Disallow: /*.json$
            Allow: /admin/publico
            Crawl-delay: 2
            Sitemap: https://a.com/sitemap.xml
        """.trimIndent())
        assertTrue(r.allowed("https://a.com/blog"))
        assertFalse(r.allowed("https://a.com/admin/x"))
        assertTrue(r.allowed("https://a.com/admin/publico/1"))
        assertFalse(r.allowed("https://a.com/dados.json"))
        assertTrue(r.allowed("https://a.com/dados.json?x=1"))
        assertEquals(2000L, r.crawlDelayMs)
        assertEquals(listOf("https://a.com/sitemap.xml"), r.sitemaps)
    }

    @Test fun robotsGroupedAgents() {
        val r = LinceLinks.parseRobots("User-agent: bot1\nUser-agent: *\nDisallow: /x")
        assertFalse(r.allowed("https://a.com/x/1"))
    }

    @Test fun pathFilterAndFileNames() {
        assertTrue(LinceLinks.pathMatches("https://a.com/blog/post-1", "/blog/*"))
        assertFalse(LinceLinks.pathMatches("https://a.com/loja", "/blog/*,/docs"))
        assertTrue(LinceLinks.pathMatches("https://a.com/qualquer", ""))
        assertEquals("index.md", LinceLinks.fileName("https://a.com/"))
        assertEquals("blog_post-1.md", LinceLinks.fileName("https://a.com/blog/post-1"))
        assertEquals("busca_q_tenis.md", LinceLinks.fileName("https://a.com/busca?q=tenis"))
    }
}
