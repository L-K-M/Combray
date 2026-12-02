package ch.lkmc.combray.core.policy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AddressPolicyTest {
    private fun primary(input: String) = AddressPolicy.interpret(input).primary

    private fun navigates(input: String, expected: String) =
        assertEquals(AddressDecision.Navigate(expected), primary(input))

    private fun searches(input: String) {
        val decision = primary(input)
        assertTrue("$input should search, was $decision", decision is AddressDecision.Search)
        assertEquals(input.trim(), (decision as AddressDecision.Search).query)
    }

    @Test
    fun completeWebAddressesNavigateAsTyped() {
        navigates("https://example.org/a?b=c#d", "https://example.org/a?b=c#d")
        navigates("  http://example.org  ", "http://example.org")
        navigates("HTTPS://EXAMPLE.ORG", "HTTPS://EXAMPLE.ORG")
    }

    @Test
    fun schemelessHostsGainHttpsAndOfferSearch() {
        val interpretation = AddressPolicy.interpret("example.org/path")
        assertEquals(AddressDecision.Navigate("https://example.org/path"), interpretation.primary)
        assertTrue(interpretation.alternative is AddressDecision.Search)

        navigates("bücher.de", "https://bücher.de")
        navigates("xn--bcher-kva.de", "https://xn--bcher-kva.de")
    }

    @Test
    fun publicHostsWithPortsOrAddressesKeepHttpsAndSearch() {
        // Next to the private ranges, and names that only look local: still public.
        val public = listOf(
            "example.org:8443", "8.8.8.8", "11.0.0.1", "172.15.0.1", "172.32.0.1", "192.169.0.1", "169.255.0.1",
            "[2001:db8::1]:8443/x", "[fe00::1]", "[fec0::1]", "keep.lan.example.org", "local.example.org",
            // Zero-padded octets are octal to Servo: this is 8.0.0.5, not 10.0.0.5.
            "010.0.0.5",
        )
        for (input in public) {
            val interpretation = AddressPolicy.interpret(input)
            assertEquals(input, AddressDecision.Navigate("https://$input"), interpretation.primary)
            assertTrue(input, interpretation.alternative is AddressDecision.Search)
        }
    }

    @Test
    fun aTypedSchemeIsKeptOnHomeAddresses() {
        assertEquals(AddressDecision.Navigate("https://192.168.1.10"), primary("https://192.168.1.10"))
        assertEquals(AddressDecision.Navigate("http://localhost:3000"), primary("http://localhost:3000"))
        assertEquals(AddressDecision.Navigate("https://keep.lan:3000"), primary("https://keep.lan:3000"))
    }

    @Test
    fun mappedAndZonedIpv6HomeAddressesGoOverHttp() {
        assertEquals(AddressDecision.Navigate("http://[::ffff:192.168.1.1]"), primary("[::ffff:192.168.1.1]"))
        assertEquals("https://[::ffff:8.8.8.8]", (primary("[::ffff:8.8.8.8]") as AddressDecision.Navigate).url)
        // A zone names the interface of a link-local address; the address alone decides.
        assertEquals(AddressDecision.Navigate("http://[fe80::1%25wlan0]"), primary("[fe80::1%25wlan0]"))
        // Malformed dotted tails are no home address (and do not throw).
        for (malformed in listOf("[::1.2]", "[::1.2.3]", "[::1.2.3.4.5]")) {
            assertNotEquals(AddressDecision.Navigate("http://$malformed"), primary(malformed))
        }
    }

    @Test
    fun privateAddressesAndLocalhostGoOverHttpWithHttpsInstead() {
        val local = listOf(
            "192.168.1.10", "10.0.0.2:8080", "172.16.0.1", "172.31.255.255/x", "127.0.0.1:3000", "169.254.1.1",
            "localhost", "LOCALHOST:8080", "[::1]:8443/x", "[0:0:0:0:0:0:0:1]", "[fd12:3456::1]", "[fe80::1]:80",
        )
        for (input in local) {
            val interpretation = AddressPolicy.interpret(input)
            assertEquals(input, AddressDecision.Navigate("http://$input"), interpretation.primary)
            assertEquals(input, AddressDecision.Navigate("https://$input"), interpretation.alternative)
        }
    }

    @Test
    fun homeNetworkNamesOfferHttpInsteadOfSearch() {
        val names = listOf(
            "keep.lan:3000", "Keep.LAN", "nas.local/x", "printer.home.arpa", "hister.internal:8080", "box.localdomain", "nas:5000",
        )
        for (input in names) {
            val interpretation = AddressPolicy.interpret(input)
            assertEquals(input, AddressDecision.Navigate("https://$input"), interpretation.primary)
            assertEquals(input, AddressDecision.Navigate("http://$input"), interpretation.alternative)
        }
    }

    @Test
    fun singleWordsSearchButIntranetHostsWithPortOrPathNavigate() {
        val word = AddressPolicy.interpret("router")
        assertTrue(word.primary is AddressDecision.Search)
        assertEquals(AddressDecision.Navigate("https://router"), word.alternative)

        navigates("nas:5000", "https://nas:5000")
        navigates("router/", "https://router/")
    }

    @Test
    fun textQueriesSearchAndAreEncodedOnce() {
        searches("what is servo")
        searches("!w Zürich")
        searches("a&b#c")
        searches("😀")
        searches("10.5")
        searches("user@example.org")
        searches("define:cat")

        val search = primary("C++ & Rust #1 ü 😀") as AddressDecision.Search
        assertEquals("https://kagi.com/search?q=C%2B%2B%20%26%20Rust%20%231%20%C3%BC%20%F0%9F%98%80", search.url)
    }

    @Test
    fun aKagiResultsAddressGivesBackItsQuery() {
        for (query in listOf("servo android build", "Zürich 😀 日本", "a&b=c", "#1 c#", "C++ a+b", "100% %20", "  padded  ")) {
            assertEquals(query, AddressPolicy.kagiQuery(AddressPolicy.kagiSearchUrl(query)))
        }

        // Kagi's own search field submits "+" for spaces. Other parameters and the fragment are
        // ignored, and of two q parameters the first counts.
        assertEquals("foo bar", AddressPolicy.kagiQuery("https://kagi.com/search?q=foo+bar"))
        assertEquals("a b", AddressPolicy.kagiQuery("HTTPS://KAGI.com/search?r=ch&q=a%20b&q=c#top"))
    }

    @Test
    fun otherAddressesAndMissingQueriesGiveNoKagiQuery() {
        val others = listOf(
            "http://kagi.com/search?q=x",
            "https://www.kagi.com/search?q=x",
            "https://kagi.com.evil.test/search?q=x",
            "https://evil.test/search?q=x",
            "https://evil.test/?u=https://kagi.com/search?q=x",
            "https://kagi.com:8443/search?q=x",
            "https://user@kagi.com/search?q=x",
            "https://kagi.com/search/?q=x",
            "https://kagi.com/images?q=x",
            "https://kagi.com/?q=x",
            // Malformed escapes give nothing rather than text the user never typed.
            "https://kagi.com/search?q=%zz",
            "not an address",
        )
        val missing = listOf(
            "https://kagi.com/search",
            "https://kagi.com/search?r=ch",
            "https://kagi.com/search?q",
            "https://kagi.com/search?q=",
            "https://kagi.com/search?q=%20",
            "https://kagi.com/search?qq=x",
            // Parameter names are case-sensitive.
            "https://kagi.com/search?Q=x",
            "https://kagi.com/search#q=x",
        )
        for (url in others + missing) {
            assertNull(url, AddressPolicy.kagiQuery(url))
        }
    }

    @Test
    fun unsafeSchemesAreRejectedNotSearched() {
        for (input in listOf("javascript:alert(1)", "data:text/html,x", "file:///etc/passwd", "intent://x#Intent;end", "ftp://example.org")) {
            assertEquals(input, AddressDecision.Rejected(RejectReason.UNSUPPORTED_SCHEME), primary(input))
        }
    }

    @Test
    fun thePdfViewerSchemeIsRejectedNotSearched() {
        val viewer = "combray-pdf://viewer-00112233445566778899aabbccddeeff"
        for (input in listOf("$viewer/pdfium/pdfium.wasm", "COMBRAY-PDF://viewer-0/", "combray-pdf:x", "$viewer/a b")) {
            assertEquals(input, AddressInterpretation(AddressDecision.Rejected(RejectReason.UNSUPPORTED_SCHEME), null), AddressPolicy.interpret(input))
        }
    }

    @Test
    fun credentialsInAddressesAreRejected() {
        assertEquals(AddressDecision.Rejected(RejectReason.EMBEDDED_CREDENTIALS), primary("https://user:secret@example.org/"))
    }

    @Test
    fun schemelessCredentialsAreRejectedNotSearched() {
        // A search would put the password in Kagi's URL and search history.
        val withCredentials = listOf(
            "admin:hunter2@192.168.1.1", "admin:hunter2@192.168.1.1:8080", "u:p@example.com/x", "admin:p@ss@nas", "admin:pw@nas!",
            "u:p@1.2.3.4.5", "admin:1234@nas",
            // A password may hold what would end an address's host.
            "admin:Ab#3x@192.168.1.1", "admin:p/ss@nas", "admin:a?b@10.0.0.2",
        )
        for (input in withCredentials) {
            val interpretation = AddressPolicy.interpret(input)
            assertEquals(input, AddressDecision.Rejected(RejectReason.EMBEDDED_CREDENTIALS), interpretation.primary)
            assertNull(input, interpretation.alternative)
        }

        // Without a colon before "@" it is no password; "define:x@example.com" is the accepted cost.
        searches("alice@example.com")
        // A path holding a colon and an "@", and a port before a path with an "@", are addresses.
        assertEquals(AddressDecision.Navigate("https://example.com/a:b@c"), primary("example.com/a:b@c"))
        assertEquals(AddressDecision.Navigate("http://localhost:3000/@me"), primary("localhost:3000/@me"))
        assertEquals(AddressDecision.Rejected(RejectReason.EMBEDDED_CREDENTIALS), primary("define:x@example.com"))
    }

    @Test
    fun credentialsHiddenBehindSlashesLongDigitsOrOtherWordsAreRejected() {
        val withCredentials = listOf(
            // Leading slashes, as in a protocol-relative address, do not hide the user name.
            "//admin:hunter2@192.168.1.1", "/user:pass@host", "\\\\admin:pw@nas",
            // Six digits are no port: this is a password.
            "admin:123456/x@nas",
            // Any word of a text with spaces.
            "Router: https://admin:hunter2@192.168.1.1", "see https://u:p@h", "(https://u:p@h)", "login admin:hunter2@nas please",
            // Extra slashes after the scheme, and a link inside another link's query.
            "see https:///admin:pw@nas", "see https:////admin:pw@192.168.1.1", "see https://a.example/r?u=https://admin:pw@nas",
            // A colon after the host that starts no port is still a host: a trailing colon, a
            // port too long, an unbracketed IPv6 address.
            "admin:pw@nas:", "admin:pw@192.168.1.1:", "admin:pw@nas:/share", "admin:pw@nas:123456", "user:pass@host:8080:9090",
            "admin:pw@host:abc/x", "admin:pw@::1", "admin:pw@fe80::1", "//admin:pw@nas:", "login admin:hunter2@192.168.1.1: please change",
        )
        for (input in withCredentials) {
            val interpretation = AddressPolicy.interpret(input)
            assertEquals(input, AddressDecision.Rejected(RejectReason.EMBEDDED_CREDENTIALS), interpretation.primary)
            assertNull(input, interpretation.alternative)
        }

        // An "@" in a link's path, a mail address and a mailto: link hold no password.
        searches("follow https://mastodon.social/@proust")
        searches("write to alice@example.com today")
        searches("write mailto:alice@example.com today")
        // What follows the "@" is no host and port: an image digest, not a password.
        searches("docker pull nginx:1.25@sha256:4c0fdaa8b6341bfdeca5f18f7837462c80cff90527ee35ef185571e1c327beac")
        searches("nginx:1.25@sha256:4c0fdaa8")
        // A five-digit port before a path with an "@" stays an address.
        assertEquals(AddressDecision.Navigate("https://nas:12345/@me"), primary("nas:12345/@me"))
    }

    @Test
    fun mailAndPhoneLinksGoToOtherApps() {
        assertEquals(AddressDecision.External("mailto:a@example.org"), primary("mailto:a@example.org"))
        assertEquals(AddressDecision.External("tel:+41123"), primary("tel:+41123"))
        // Not host "tel" with port 112.
        assertEquals(AddressDecision.External("tel:112"), primary("tel:112"))
    }

    @Test
    fun pastedAddressesWithSpacesStayAddresses() {
        navigates("https://example.org/a b", "https://example.org/a%20b")
        // A pasted link can carry any whitespace, not only a literal space.
        navigates("https://example.org/a\tb", "https://example.org/a%20b")
        navigates("https://example.org/a\nb", "https://example.org/a%20b")
        navigates("https://example.org/a\u00A0b", "https://example.org/a%20b")
        assertEquals(AddressDecision.Rejected(RejectReason.EMBEDDED_CREDENTIALS), primary("https://user:secret@example.org/a b"))
        assertEquals(AddressDecision.Rejected(RejectReason.UNSUPPORTED_SCHEME), primary("javascript: alert(1)"))
    }

    @Test
    fun outOfRangePortsAreMalformedAddresses() {
        for (input in listOf(
            "example.org:99999",
            "https://example.org:99999",
            "http://example.org:65536/x",
            "[::1]:99999",
            "nas:123456",
            "example.org:655356/path",
            // A digit run that overflows Int is still out of range.
            "example.org:9999999",
            "https://example.org:99999999999999999999",
        )) {
            val interpretation = AddressPolicy.interpret(input)
            assertEquals(input, AddressDecision.Rejected(RejectReason.MALFORMED_ADDRESS), interpretation.primary)
            assertNull(input, interpretation.alternative)
        }
        // A port in range is still an address, and a non-numeric suffix is not a port at all.
        navigates("example.org:65535", "https://example.org:65535")
        navigates("https://example.org:65535", "https://example.org:65535")
    }

    @Test
    fun multiWordQueriesThatMentionAPortStillSearch() {
        // A sentence that happens to contain host:port is a search, not a malformed address.
        for (input in listOf("go to example.org:99999", "dilution 1:1000000", "fix port 70000 please:65536")) {
            searches(input)
        }
    }

    @Test
    fun emptyAndMalformedInputIsRejected() {
        assertEquals(AddressDecision.Rejected(RejectReason.EMPTY), primary("   "))
        assertEquals(AddressDecision.Rejected(RejectReason.MALFORMED_ADDRESS), primary("https://"))
        assertNull(AddressPolicy.interpret("https://").alternative)
    }

    @Test
    fun impossiblePortsAreRejectedInsteadOfOfferedForNavigation() {
        val invalid = listOf(
            "https://example.org:0/",
            "http://example.org:65536/",
            "https://example.org:99999/",
            "https://example.org:123456/",
            "http://localhost:0/",
            "http://[::1]:65536/",
            "example.org:0",
            "localhost:65536",
            "keep.lan:99999/path",
            "[::1]:65536/",
        )
        for (input in invalid) {
            assertEquals(input, AddressDecision.Rejected(RejectReason.MALFORMED_ADDRESS), primary(input))
            assertNull(input, AddressPolicy.interpret(input).alternative)
        }
    }

    @Test
    fun validPortBoundariesAndIpv6PortsStillNavigate() {
        for (input in listOf(
            "https://example.org:1/",
            "https://example.org:65535/",
            "https://example.org:/",
            "http://localhost:8080/",
            "https://[::1]:8443/path",
            "example.org:1",
            "localhost:65535",
            "[::1]:443/path",
        )) {
            assertTrue(input, primary(input) is AddressDecision.Navigate)
        }
    }

    @Test
    fun credentialsAreRemovedFromWebAddressesAndNothingElseChanges() {
        assertEquals("http://localhost:8766/auth.html", HostNames.withoutCredentials("http://ada:lovelace@localhost:8766/auth.html"))
        assertEquals("https://example.org/", HostNames.withoutCredentials("https://ada@example.org/"))
        assertEquals("http://[::1]:8080/x", HostNames.withoutCredentials("http://ada:lovelace@[::1]:8080/x"))
        assertEquals("HTTPS://example.org/a", HostNames.withoutCredentials("HTTPS://a%40b:p%3A%40ss@example.org/a"))
        assertEquals("https://example.org/@ada?to=ada@example.org#x@y", HostNames.withoutCredentials("https://ada:pw@example.org/@ada?to=ada@example.org#x@y"))
        for (unchanged in listOf(
            "https://example.org/@ada?to=ada@example.org#x@y",
            "http://[2001:db8::1]:8080/",
            "mailto:ada@example.org",
            "http:ada@example.org",
            "about:blank",
            "",
        )) {
            assertEquals(unchanged, HostNames.withoutCredentials(unchanged))
        }
    }

    @Test
    fun hostMatchingIsByLabelNotBySuffixString() {
        assertTrue(HostNames.matches("a.example.com", "example.com", includeSubdomains = true))
        assertFalse(HostNames.matches("badexample.com", "example.com", includeSubdomains = true))
        assertFalse(HostNames.matches("a.example.com", "example.com", includeSubdomains = false))
        assertEquals("xn--bcher-kva.de", HostNames.of("https://BÜCHER.de./x"))
    }

    @Test
    fun wwwMergesOnlyWhenItIsASpellingVariant() {
        assertEquals("example.com", HostNames.mergedSite("www.example.com"))
        assertEquals("sub.example.com", HostNames.mergedSite("www.sub.example.com"))
        assertEquals("example.net", HostNames.mergedSite("example.net"))
        // "www.com" names the site itself: stripping would leave the bare suffix "com".
        assertEquals("www.com", HostNames.mergedSite("www.com"))
        // A longer remainder still strips; "www.co.uk" cannot be a registered site anyway.
        assertEquals("co.uk", HostNames.withoutWwwLabel("www.co.uk"))
        // The www form of a dotless merged key is its own site, not a spelling of it.
        assertEquals(listOf("example.com", "www.example.com"), HostNames.siteSpellings("example.com"))
        assertEquals(listOf("com"), HostNames.siteSpellings("com"))
        assertEquals(listOf("www.com", "www.www.com"), HostNames.siteSpellings("www.com"))
    }

    @Test
    fun onlyAnAuthorityRightAfterSchemeSlashesNamesAHost() {
        // A data: page chooses its own address: "://" inside it names no site.
        assertNull(HostNames.of("data:text/html,<!--://accounts.example.com/-->"))
        assertNull(HostNames.of("data:text/html,x://accounts.example.com/"))
        assertNull(HostNames.of("data://accounts.example.com/x"))
        assertNull(HostNames.of("javascript://accounts.example.com/%0Aalert(1)"))
        assertNull(HostNames.of("file://accounts.example.com/x"))
        assertNull(HostNames.of("file:///sdcard/a.html"))
        assertNull(HostNames.of("about:blank"))
        assertNull(HostNames.of("mailto:a@accounts.example.com"))

        // Nor does any scheme but http(s), a page's own included.
        assertNull(HostNames.of("intent://accounts.example.com/x#Intent;end"))
        assertNull(HostNames.of("content://accounts.example.com/x"))
        assertNull(HostNames.of("view-source://accounts.example.com/"))
        assertNull(HostNames.of("a.b://accounts.example.com/"))
        assertNull(HostNames.of("ws://accounts.example.com/"))

        // A blob: address belongs to the web page that made it.
        assertEquals("a.test", HostNames.of("blob:https://a.test/0f1e"))
        assertNull(HostNames.of("blob:null/0f1e"))
        assertNull(HostNames.of("blob:data:text/html,x://accounts.example.com/"))

        assertEquals("example.org", HostNames.of("https://example.org/a?next=https://other.test/"))
        assertEquals("example.org", HostNames.of("  https://example.org/a"))
        assertEquals("a.test", HostNames.of("BLOB:HTTPS://a.test/0f1e"))
        assertEquals("www.example.org", HostNames.of("http://user@WWW.example.org:8080/"))
        assertEquals("xn--bcher-kva.de", HostNames.of("https://bücher.de/a?next=https://other.test/"))
    }

    @Test
    fun hostsShowInUnicodeOnlyWhenTheyCannotImitateAnotherSite() {
        assertEquals("bücher.de", HostNames.forDisplay("xn--bcher-kva.de"))
        assertEquals("日本語.jp", HostNames.forDisplay("xn--wgv71a119e.jp"))
        assertEquals("example.org", HostNames.forDisplay("example.org"))

        // Cyrillic "аррӏе", Latin with one Cyrillic letter, Latin alpha, Greek: all stay punycode.
        assertEquals("xn--80ak6aa92e.com", HostNames.forDisplay("xn--80ak6aa92e.com"))
        assertEquals("xn--pypal-4ve.com", HostNames.forDisplay("xn--pypal-4ve.com"))
        assertEquals("xn--pple-p5b.com", HostNames.forDisplay("xn--pple-p5b.com"))
        assertEquals("xn--hxakic4aa.gr", HostNames.forDisplay("xn--hxakic4aa.gr"))
    }

    @Test
    fun latinLookAlikesAndStrayKanaMarksStayPunycode() {
        // Dotless i, kra, l with stroke, thorn: Latin letters that pass for i, k, l and p.
        for (spoof in listOf("gıthub.com", "ĸagi.com", "łinkedin.com", "þaypal.com", "tーonline.de", "ー.jp")) {
            val ascii = HostNames.normalize(spoof)!!
            assertTrue(ascii, ascii.startsWith("xn--"))
            assertEquals(spoof, ascii, HostNames.forDisplay(ascii))
        }
    }

    @Test
    fun scriptsWithVowelSignsAndKanaLengthMarksShowInUnicode() {
        for (host in listOf("ソニー.jp", "हिंदी.भारत", "ไทย.th")) {
            assertEquals(host, HostNames.forDisplay(HostNames.normalize(host)!!))
        }
    }
}
