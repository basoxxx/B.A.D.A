package app.bada.rapstudio

import app.bada.rapstudio.music.Spotify
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SpotifyTest {
    @Test fun link() {
        assertEquals("playlist" to "37i9dQZF1DX0XUsuxWHRQd", Spotify.link("guarda https://open.spotify.com/playlist/37i9dQZF1DX0XUsuxWHRQd?si=abc"))
        assertEquals("album" to "4yP0hdKOZPNshxUOjY0cZj", Spotify.link("https://open.spotify.com/intl-it/album/4yP0hdKOZPNshxUOjY0cZj"))
        assertNull(Spotify.link("https://youtube.com/watch?v=x"))
    }

    @Test fun textList() {
        val l = Spotify.parseTextList("1. Sfera Ebbasta - Ciny\nGuè – Chico\n\nsolo titolo\nhttps://x")
        assertEquals(3, l.size)
        assertEquals(Spotify.Wanted("Ciny", "Sfera Ebbasta"), l[0])
        assertEquals("Guè", l[1].artist)
        assertEquals(Spotify.Wanted("solo titolo", ""), l[2])
    }

    @Test fun pickPrefersOriginal() {
        val w = Spotify.Wanted("Ciny", "Sfera Ebbasta", 200)
        val r = listOf(
            Spotify.Candidate("Ciny (karaoke)", "Karaoke Italia", 200),
            Spotify.Candidate("Sfera Ebbasta - Ciny", "Sfera Ebbasta - Topic", 201),
        )
        assertEquals(1, Spotify.pick(r, w))
        assertNull(Spotify.pick(emptyList(), w))
    }
}

class SpotifyEmbedTest {
    @Test fun parsesNextData() {
        val json = """{"props":{"pageProps":{"state":{"data":{"entity":{"name":"Rap IT","trackList":[
            {"title":"Ciny","subtitle":"Sfera Ebbasta","duration":200000},{"title":"Chico","subtitle":"Guè, Marracash","duration":180500}]}}}}}}"""
        val html = "<html><script id=\"__NEXT_DATA__\" type=\"application/json\">$json</script></html>"
        val (name, l) = Spotify.parseEmbed(html)
        assertEquals("Rap IT", name)
        assertEquals(2, l.size)
        assertEquals(Spotify.Wanted("Chico", "Guè, Marracash", 180), l[1])
    }
}

class YouTubePlaylistLinkTest {
    @Test fun links() {
        assertEquals("https://www.youtube.com/playlist?list=PLx0sYbCqOb8TBPRdmBHs5Iftvv9TPboYG",
            app.bada.rapstudio.net.YouTube.playlistLink("https://music.youtube.com/playlist?list=PLx0sYbCqOb8TBPRdmBHs5Iftvv9TPboYG&si=x"))
        assertEquals("https://www.youtube.com/playlist?list=RDCLAK5uy_kmPRjHDECIcuVwnKsx2Ng7fyNgFKWNJFs",
            app.bada.rapstudio.net.YouTube.playlistLink("https://www.youtube.com/watch?v=abc&list=RDCLAK5uy_kmPRjHDECIcuVwnKsx2Ng7fyNgFKWNJFs"))
        assertNull(app.bada.rapstudio.net.YouTube.playlistLink("https://youtu.be/abc"))
    }
}
