package fr.famille.lermine.data

data class SuggestedFeed(val url: String, val title: String, val pitch: String)

/** Podcasts offered in parent mode; each feed was checked to parse and to serve its audio. */
object Suggestions {
    val FEEDS = listOf(
        SuggestedFeed(
            "https://radiofrance-podcast.net/podcast09/podcast_d555ed4e-dbe5-4908-912e-b3169f9ceede.xml",
            "Une histoire et… Oli",
            "Des auteurs inventent et lisent une histoire, environ 10 min.",
        ),
        SuggestedFeed(
            "https://feeds.acast.com/public/shows/670d1795df4dd6f896655670",
            "Encore une histoire",
            "Contes classiques et albums jeunesse lus à voix haute.",
        ),
        SuggestedFeed(
            "https://feed.ausha.co/B6r8OclKP6gn",
            "La grande histoire de Pomme d'Api",
            "Histoires courtes pour les 3–7 ans, idéales avant de dormir.",
        ),
        SuggestedFeed(
            "https://feeds.acast.com/public/shows/ecc4ef0f-1ca8-4ca0-90f2-cce7084aff43",
            "Mythes et Légendes",
            "Dieux, héros et créatures racontés aux enfants (Quelle Histoire).",
        ),
        SuggestedFeed(
            "https://feeds.acast.com/public/shows/7d33ac6d-38cc-44d0-9b5a-8b1d98abf0fb",
            "Quelle Histoire Présente",
            "Personnages et peuples de l'Histoire, en épisodes courts.",
        ),
        SuggestedFeed(
            "https://radiofrance-podcast.net/podcast09/podcast_3d680a63-ec3d-11e1-a7b7-782bcb76618d.xml",
            "Les P'tits Bateaux",
            "Des spécialistes répondent aux questions des enfants.",
        ),
        SuggestedFeed(
            Library.DEFAULT_FEEDS[0].url,
            "Les Odyssées",
            "Grands moments de l'Histoire racontés comme des aventures.",
        ),
        SuggestedFeed(
            Library.DEFAULT_FEEDS[1].url,
            "Bestioles",
            "Un animal par épisode, raconté avec humour.",
        ),
    )

    fun notYetAdded(feeds: List<Feed>): List<SuggestedFeed> {
        val added = feeds.map { it.url }.toSet()
        return FEEDS.filterNot { it.url in added }
    }
}
