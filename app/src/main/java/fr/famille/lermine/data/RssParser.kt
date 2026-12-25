package fr.famille.lermine.data

import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.InputStream
import java.text.SimpleDateFormat
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory

object RssParser {
    data class Result(val title: String, val episodes: List<Episode>)

    private const val ITUNES = "http://www.itunes.com/dtds/podcast-1.0.dtd"
    private val TAGS = Regex("<[^>]+>")
    private val SPACES = Regex("\\s+")

    fun parse(input: InputStream, feedUrl: String): Result {
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            runCatching { isExpandEntityReferences = false }
        }
        val root = factory.newDocumentBuilder().parse(input).documentElement
        val channel = root.children().firstOrNull { it.isPlain("channel") }
            ?: throw IllegalArgumentException("Cette adresse n'est pas un flux de podcast.")

        var title = feedUrl
        var channelImage: String? = null
        val items = mutableListOf<Episode>()
        for (el in channel.children()) {
            when {
                el.isPlain("title") -> title = el.textContent.trim()
                el.isItunes("image") -> if (channelImage == null) channelImage = el.getAttribute("href").ifBlank { null }
                el.isPlain("image") -> if (channelImage == null) {
                    channelImage = el.children().firstOrNull { it.isPlain("url") }?.textContent?.trim()
                }
                el.isPlain("item") -> parseItem(el, feedUrl)?.let(items::add)
            }
        }
        val episodes = items
            .map { if (it.imageUrl == null) it.copy(imageUrl = channelImage) else it }
            .distinctBy { it.id }
            .sortedByDescending { it.pubDateMs }
        return Result(title, episodes)
    }

    private fun parseItem(item: Element, feedUrl: String): Episode? {
        var title = ""
        var description = ""
        var summary = ""
        var audio: String? = null
        var guid: String? = null
        var image: String? = null
        var date = 0L
        var duration = 0L
        for (el in item.children()) {
            when {
                el.isPlain("title") -> title = el.textContent.trim()
                el.isPlain("description") -> description = el.textContent
                el.isItunes("summary") -> summary = el.textContent
                el.isPlain("enclosure") -> audio = el.getAttribute("url").trim().ifBlank { null }
                el.isPlain("guid") -> guid = el.textContent.trim().ifBlank { null }
                el.isPlain("pubDate") -> date = parseDate(el.textContent)
                el.isItunes("duration") -> duration = parseDuration(el.textContent)
                el.isItunes("image") -> image = el.getAttribute("href").trim().ifBlank { null }
            }
        }
        val url = audio ?: return null
        return Episode(
            id = guid ?: url,
            feedUrl = feedUrl,
            title = title.ifBlank { "Sans titre" },
            description = clean(description.ifBlank { summary }).take(400),
            audioUrl = url,
            imageUrl = image,
            pubDateMs = date,
            durationSec = duration,
        )
    }

    fun parseDuration(s: String?): Long {
        if (s.isNullOrBlank()) return 0
        var total = 0L
        for (part in s.trim().split(":")) {
            val n = part.trim().toDoubleOrNull() ?: return 0
            total = total * 60 + n.toLong()
        }
        return total
    }

    fun parseDate(s: String): Long {
        val text = s.trim()
        for (pattern in listOf("EEE, dd MMM yyyy HH:mm:ss Z", "dd MMM yyyy HH:mm:ss Z", "EEE, dd MMM yyyy HH:mm Z")) {
            runCatching { return SimpleDateFormat(pattern, Locale.US).parse(text)!!.time }
        }
        return 0
    }

    private fun clean(html: String): String =
        TAGS.replace(html, " ").replace("&nbsp;", " ").replace("&amp;", "&")
            .replace("&#39;", "'").replace("&quot;", "\"").replace(SPACES, " ").trim()

    private fun Element.children(): List<Element> {
        val list = ArrayList<Element>()
        val nodes = childNodes
        for (i in 0 until nodes.length) {
            val n = nodes.item(i)
            if (n.nodeType == Node.ELEMENT_NODE) list.add(n as Element)
        }
        return list
    }

    private fun Element.name(): String = localName ?: tagName.substringAfter(':')
    private fun Element.isPlain(n: String) = name() == n && namespaceURI.isNullOrEmpty()
    private fun Element.isItunes(n: String) = name() == n && namespaceURI == ITUNES
}
