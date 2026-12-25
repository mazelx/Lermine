package fr.famille.lermine

import fr.famille.lermine.data.Http
import fr.famille.lermine.data.Library
import fr.famille.lermine.data.RssParser
import fr.famille.lermine.data.Text
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import fr.famille.lermine.data.Suggestions
import org.junit.Test

class FeedTest {

    private fun sample() = javaClass.getResourceAsStream("/sample_feed.xml")!!.use {
        RssParser.parse(it, "https://example.org/feed.xml")
    }

    @Test
    fun parsesChannelAndEpisodes() {
        val result = sample()
        assertEquals("Les Odyssées", result.title)
        // Item without audio dropped, duplicate guid kept once.
        assertEquals(listOf("ep-flamel", "ep-titanic", "https://example.org/noguid.mp3"), result.episodes.map { it.id })
    }

    @Test
    fun readsEpisodeDetails() {
        val episodes = sample().episodes.associateBy { it.id }
        val titanic = episodes.getValue("ep-titanic")
        assertEquals("Les orphelins du Titanic", titanic.title)
        assertEquals("https://example.org/titanic.m4a", titanic.audioUrl)
        assertEquals("https://example.org/titanic.jpg", titanic.imageUrl)
        assertEquals(17 * 60 + 47L, titanic.durationSec)
        assertEquals("Deux petits garçons & un naufrage .", titanic.description)
        assertTrue(titanic.pubDateMs > 0)

        val flamel = episodes.getValue("ep-flamel")
        assertEquals("https://example.org/channel.jpg", flamel.imageUrl)
        assertEquals(1067L, flamel.durationSec)
        assertEquals(750L, episodes.getValue("https://example.org/noguid.mp3").durationSec)
    }

    @Test
    fun shortTitlesAndSearch() {
        assertEquals("Nicolas Flamel", Text.shortTitle("Les Odyssées à l'école des sorciers : Nicolas Flamel"))
        assertEquals("Les orphelins du Titanic", Text.shortTitle("Les orphelins du Titanic"))
        val normalized = Text.normalize("La découverte de l'épave du Titanic")
        assertTrue(Text.matches(normalized, "EPAVE titanic"))
        assertTrue(!Text.matches(normalized, "pirate"))
    }

    /** Reads the two real feeds. Runs in CI (LIVE_FEEDS=1), skipped offline. */
    @Test
    fun liveFeedsAreReadable() {
        assumeTrue(System.getenv("LIVE_FEEDS") == "1")
        for (feed in Library.DEFAULT_FEEDS) {
            val result = Http.fetchFeed(feed.url)
            val titanic = result.episodes.filter { Text.normalize(it.title).contains("titanic") }
            println("FLUX « ${result.title} » : ${result.episodes.size} épisodes ; Titanic : ${titanic.map { it.title }}")
            assertTrue("Flux vide : ${feed.url}", result.episodes.isNotEmpty())
            assertTrue(result.episodes.all { it.audioUrl.startsWith("https://") })
            if (feed.title == "Les Odyssées") assertTrue("Pas d'épisode Titanic", titanic.isNotEmpty())
        }
    }

    /** Every suggested podcast must parse and point to downloadable audio. Runs in CI (LIVE_FEEDS=1). */
    @Test
    fun liveSuggestionsAreReadable() {
        assumeTrue(System.getenv("LIVE_FEEDS") == "1")
        assertEquals(Suggestions.FEEDS.size, Suggestions.FEEDS.map { it.url }.toSet().size)
        for (suggestion in Suggestions.FEEDS) {
            val result = Http.fetchFeed(suggestion.url)
            println("SUGGESTION « ${suggestion.title} » : ${result.episodes.size} épisodes")
            assertTrue("Flux vide : ${suggestion.url}", result.episodes.isNotEmpty())
            assertTrue(result.episodes.all { it.audioUrl.startsWith("http") })
        }
    }

    @Test
    fun suggestionsHideFeedsAlreadyAdded() {
        val left = Suggestions.notYetAdded(Library.DEFAULT_FEEDS)
        assertEquals(Suggestions.FEEDS.size - 2, left.size)
        assertTrue(left.none { s -> Library.DEFAULT_FEEDS.any { it.url == s.url } })
    }
}
