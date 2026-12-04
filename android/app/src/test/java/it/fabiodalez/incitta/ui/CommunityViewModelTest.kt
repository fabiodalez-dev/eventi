package it.fabiodalez.incitta.ui

import androidx.lifecycle.SavedStateHandle
import it.fabiodalez.incitta.R
import it.fabiodalez.incitta.community.WhatsappHandshake
import it.fabiodalez.incitta.data.AvatarPhoto
import it.fabiodalez.incitta.data.AvatarSource
import it.fabiodalez.incitta.data.CommunityApi
import it.fabiodalez.incitta.data.CommunityInputException
import it.fabiodalez.incitta.data.CommunityProfilePage
import it.fabiodalez.incitta.data.FakePhone
import it.fabiodalez.incitta.data.Session
import it.fabiodalez.incitta.data.communityVenueUrl
import it.fabiodalez.incitta.data.occurrenceJson
import it.fabiodalez.incitta.data.ok
import it.fabiodalez.incitta.data.refused
import it.fabiodalez.incitta.data.user
import it.fabiodalez.incitta.ui.management.common.UiText
import java.io.IOException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonArray
import org.junit.Assert.*
import org.junit.Test

/*
 * La schermata community sulla JVM: una pila di sezioni, i filtri, i moduli
 * (commento, verifica WhatsApp, profilo, pubblicazione), le finestre di
 * segnalazione e di blocco, l'esito di ogni azione. Stesso telefono finto
 * delle altre prove; il passaggio del codice da WhatsApp e la lettura della
 * foto sono due finti che ricordano che cosa gli è stato chiesto.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class CommunityViewModelTest : ScreenViewModelTest() {
    private val verified = Session("gettone-di-marta", user(7, "marta@esempio.it").copy(emailVerified = true), null)
    private val events = mutableListOf<CommunityEvent>()

    private class Handshake(var supported: Boolean = true) : WhatsappHandshake {
        val calls = mutableListOf<String>()
        override fun begin(token: String): String? { calls += "begin"; return if (supported) "passaggio-1" else null }
        override fun bind(id: String, token: String, challengeId: String) { calls += "bind $id $challengeId" }
        override fun clear() { calls += "clear" }
    }
    private val handshake = Handshake()

    private val avatars = AvatarSource { uri ->
        if (uri == "content://foto/buona") AvatarPhoto(byteArrayOf(1, 2, 3), "image/png") else throw CommunityInputException("Scegli una foto JPG, PNG o WebP fino a 2 MB.")
    }

    private fun member(emailVerified: Boolean = true) = FakePhone(network, verified.copy(user = verified.user.copy(emailVerified = emailVerified))).also { phone ->
        phone.server.on("GET", "me") { ok("""{"id":7,"email":"marta@esempio.it","email_verified":$emailVerified,"community_access":{"eligible":true}}""") }
    }

    private fun FakePhone.model(initial: String = "feed", saved: SavedStateHandle = SavedStateHandle()): CommunityViewModel {
        val session = sessions.session.value
        return CommunityViewModel(CommunityApi(api, session?.token, avatars), handshake, saved, initial, session?.user).kept()
    }

    /** Il ViewModel con la prima sezione già letta e i suoi segnali al guscio raccolti in `events`. */
    private fun TestScope.opened(phone: FakePhone, initial: String = "feed", saved: SavedStateHandle = SavedStateHandle()): CommunityViewModel {
        val model = phone.model(initial, saved)
        backgroundScope.launch(main) { model.events.collect { events += it } }
        settle()
        return model
    }

    /* I segnali li raccoglie una coroutine di sfondo, che `advanceUntilIdle` da solo non aspetta. */
    private fun TestScope.settle() { advanceUntilIdle(); runCurrent() }

    private fun FakePhone.calls(method: String, path: String) = server.seen(method, path)
    private fun FakePhone.changes() = server.arrived.filter { it.method != "GET" }.map { it.toString() }

    private fun profileJson(handle: String = "marta", own: Boolean = true, extra: String = "") =
        """{"id":4,"user_id":${if (own) 7 else 9},"handle":"$handle","display_name":"Marta R.","bio":"Concerti e teatro","avatar_url":null,"verified":true,"city":"Padova","city_id":2,
            "visibility":"public","indexable":true,"followers_count":3,"following_count":5,"is_following":false,"is_own":$own$extra}"""
    private fun postJson(id: Long, canComment: Boolean = true, occurrence: String = occurrenceJson(21)) =
        """{"id":$id,"body":"Ci vediamo lì","intent":"attend","published_at":"2026-12-01T10:00:00+00:00","author":${profileJson("luca", own = false)},"occurrence":$occurrence,"is_own":false,"can_comment":$canComment}"""
    private val emptyList = ok("[]", """{"next_cursor":null,"has_more":false}""")

    // ---- sezioni, filtri, pagine

    @Test fun theFeedIsReadWithTheChosenFiltersAndPages() = screen {
        val phone = member()
        phone.server.on("GET", "community/feed") { ok("[${postJson(12)},${postJson(13, occurrence = "[]")}]", """{"next_cursor":null,"has_more":true,"next_page":2}""") }
        val model = opened(phone)
        val feed = model.state.value.section as CommunitySection.Feed
        assertEquals(listOf(12L, 13L), feed.posts.map { it.id })
        assertEquals("luca", feed.posts.first().author.handle)
        assertEquals(21L, feed.posts.first().occurrence(phone.api.json)?.occurrenceId)
        assertNull("una data malformata non rompe la bacheca: la pubblicazione resta, senza la riga dell'evento", feed.posts.last().occurrence(phone.api.json))
        assertTrue(model.state.value.hasMore)
        assertFalse(model.state.value.loading)
        assertEquals("gettone-di-marta", phone.calls("GET", "community/feed").single().token)
        assertEquals("community/feed?page=1&scope=following&sort=recent&past=0", phone.calls("GET", "community/feed").single().target)

        model.nextPage(); settle()
        model.discover(true); settle()
        model.eventOrder(true); model.past(true); settle()
        assertEquals(
            listOf("page=2&scope=following&sort=recent&past=0", "page=1&scope=discover&sort=recent&past=0", "page=1&scope=discover&sort=event&past=1"),
            phone.calls("GET", "community/feed").drop(1).map { it.target.substringAfter('?') }.distinct(),
        )
        assertEquals("cambiando filtro si torna alla prima pagina", 1, model.state.value.saved.page)
        model.previousPage(); settle()
        assertEquals("dalla prima pagina non si va indietro", 1, model.state.value.saved.page)
    }

    @Test fun aGuestStartsFromPeopleAndAsksOnlyPublicPages() = screen {
        val phone = phone(signedIn = false)
        phone.server.on("GET", "community/people") { ok("[${profileJson("luca", own = false)}]", """{"has_more":false}""") }
        val model = opened(phone)
        assertFalse(model.state.value.signedIn)
        assertEquals(listOf("people"), model.state.value.saved.stack)
        assertEquals("luca", (model.state.value.section as CommunitySection.People).people.single().handle)
        assertNull("da ospiti la richiesta parte senza token", phone.calls("GET", "community/people").single().token)
        assertEquals("niente profilo da rileggere per chi non è collegato", 0, phone.calls("GET", "me").size)

        /* Il guscio chiede la bacheca (un collegamento): da ospiti si resta su Persone. */
        model.open("feed"); settle()
        assertEquals(listOf("people"), model.state.value.saved.stack)

        model.search("jazz"); settle()
        assertEquals("scrivere nel campo non cerca da solo", 1, phone.calls("GET", "community/people").size)
        model.submitSearch(); settle()
        model.featured(true); settle()
        assertEquals(listOf("page=1&q=&featured=0", "page=1&q=jazz&featured=0", "page=1&q=jazz&featured=1"), phone.calls("GET", "community/people").map { it.target.substringAfter('?') })
    }

    @Test fun withAnUnconfirmedEmailOnlyPublicSectionsAreAskedAndTheLinkCanBeSentAgain() = screen {
        val phone = member(emailVerified = false)
        phone.server.on("GET", "community/people") { emptyList }
        phone.server.on("POST", "auth/verification/resend") { ok("{}") }
        val model = opened(phone)
        assertNull("la bacheca non si chiede: il server risponderebbe di confermare l'email", model.state.value.section)
        assertEquals(0, phone.calls("GET", "community/feed").size)
        assertEquals(false, model.state.value.user?.emailVerified)

        model.resendEmail(); model.resendEmail(); settle()
        assertEquals("un doppio tocco manda una email sola", 1, phone.calls("POST", "auth/verification/resend").size)
        assertEquals(CommunityStatus.SAVED, model.state.value.saved.status)

        model.navigate("people"); settle()
        assertTrue(model.state.value.section is CommunitySection.People)
    }

    @Test fun sectionsStackAndBackUnstacksUntilTheScreenCloses() = screen {
        val phone = member()
        phone.server.on("GET", "community/feed") { emptyList }
        phone.server.on("GET", "community/people") { emptyList }
        phone.server.on("GET", "community/posts/12") { ok("""{"post":${postJson(12)},"comments":[],"has_more":false}""") }
        val model = opened(phone)
        model.nextPage(); settle()
        model.navigate("post/12"); settle()
        model.commentBody("Bozza")
        model.navigate("post/12")
        assertEquals("la sezione già davanti non si impila due volte", listOf("feed", "post/12"), model.state.value.saved.stack)
        assertEquals("e la bozza resta", "Bozza", model.state.value.saved.post.body)
        model.navigate("people"); settle()
        assertEquals(listOf("feed", "post/12", "people"), model.state.value.saved.stack)

        assertTrue(model.back())
        assertNull("tornando la sezione si rilegge", model.state.value.section)
        settle()
        assertEquals("post/12", model.state.value.route)
        assertEquals("ogni sezione riparte senza il modulo di quella di prima", "", model.state.value.saved.post.body)
        assertTrue(model.back()); settle()
        assertEquals("e dalla prima pagina", 1, model.state.value.saved.page)
        assertFalse("dalla prima sezione «indietro» chiude la community", model.back())
    }

    @Test fun theShellAddressCountsOnlyWhenItChanges() = screen {
        val phone = member()
        phone.server.on("GET", "community/feed") { emptyList }
        phone.server.on("GET", "community/people") { emptyList }
        phone.server.on("GET", "community/whatsapp") { ok("""{"exempt":false,"available":true,"autofill_available":false,"verified":false,"challenge_id":null}""") }
        val saved = SavedStateHandle()
        val model = opened(phone, saved = saved)
        model.navigate("people"); settle()

        /* Dopo una rotazione il guscio ripete lo stesso indirizzo: la pila ritrovata resta com'è. */
        model.open("feed"); settle()
        assertEquals(listOf("feed", "people"), model.state.value.saved.stack)
        val reborn = phone.model("feed", saved)
        reborn.open("feed"); settle()
        assertEquals(listOf("feed", "people"), reborn.state.value.saved.stack)

        /* Un avviso con la community già aperta porta a un'altra sezione. */
        model.open("whatsapp"); settle()
        assertEquals(listOf("feed", "people", "whatsapp"), model.state.value.saved.stack)
        model.openWhatsapp()
        assertEquals("già lì: non si impila di nuovo", 3, model.state.value.saved.stack.size)
    }

    // ---- commenti, segnalazioni, blocchi

    @Test fun aCommentIsSentOnceAndItsErrorGoesUnderTheField() = screen {
        val phone = member()
        phone.server.on("GET", "community/posts/12") { ok("""{"post":${postJson(12)},"comments":[{"id":5,"parent_id":null,"body":"Bello","display_name":"Luca","handle":"luca","can_delete":false}],"has_more":false}""") }
        phone.server.on("POST", "community/posts/12/comments") { invalid("body" to "Completa il tuo profilo prima di commentare.") }
        val model = opened(phone, "post/12")
        val page = (model.state.value.section as CommunitySection.Post).page
        assertEquals("Luca", page.comments.single().displayName)
        assertNull(page.comments.single().parentId)

        model.replyTo(5); model.commentBody("Vengo anch'io")
        model.sendComment(); settle()
        assertEquals("Completa il tuo profilo prima di commentare.", model.state.value.errors.field("post.body"))
        assertNull("niente in cima: l'errore è sul campo", model.state.value.saved.error)
        assertEquals("Vengo anch'io", model.state.value.saved.post.body)
        assertNull(model.state.value.saved.status)

        phone.server.on("POST", "community/posts/12/comments") { ok("""{"id":6}""") }
        model.sendComment()
        assertTrue(model.state.value.busy)
        model.sendComment(); settle()
        val sent = phone.calls("POST", "community/posts/12/comments")
        assertEquals("uno rifiutato e uno riuscito: il doppio tocco non pubblica due commenti", 2, sent.size)
        assertEquals("Vengo anch'io", sent.last().json().string("body"))
        assertEquals("5", sent.last().json().string("parent_id"))
        assertEquals(CommunityPostForm(), model.state.value.saved.post)
        assertEquals(CommunityStatus.SAVED, model.state.value.saved.status)
        assertTrue(model.state.value.errors.isEmpty)
        assertEquals("dopo l'azione si rileggono la sezione e il profilo di chi guarda", 2, phone.calls("GET", "community/posts/12").size)
        assertFalse(model.state.value.busy)
    }

    @Test fun withoutNetworkTheErrorIsToldAndTheDraftStays() = screen {
        val phone = member()
        phone.server.on("GET", "community/posts/12") { ok("""{"post":${postJson(12)},"comments":[],"has_more":false}""") }
        phone.server.on("POST", "community/posts/12/comments") { throw IOException("rete assente") }
        val model = opened(phone, "post/12")
        model.commentBody("Vengo anch'io")
        model.sendComment(); settle()
        assertEquals("Non riesco a raggiungere il server. Controlla Wi-Fi o rete mobile e riprova.", model.state.value.saved.error)
        assertEquals("Vengo anch'io", model.state.value.saved.post.body)
        assertFalse(model.state.value.busy)

        /* Anche la lettura di una sezione dice quando manca la rete, e «Aggiorna» riprova. */
        phone.server.on("GET", "community/posts/12") { throw IOException("rete assente") }
        model.refresh(); settle()
        assertEquals("Non riesco a raggiungere il server. Controlla Wi-Fi o rete mobile e riprova.", model.state.value.saved.error)
        assertFalse(model.state.value.loading)
    }

    @Test fun a401ClosesTheSession() = screen {
        val phone = member()
        phone.server.on("GET", "community/feed") { unauthenticated }
        val model = opened(phone)
        assertNull("la sessione è chiusa per tutta l'app", phone.sessions.session.value)
        assertEquals("La sessione è scaduta: accedi di nuovo.", model.state.value.saved.error)
    }

    @Test fun everythingWrittenComesBackAfterTheProcessDies() = screen {
        val phone = member()
        phone.server.on("GET", "community/feed") { emptyList }
        phone.server.on("GET", "community/posts/12") { ok("""{"post":${postJson(12)},"comments":[],"has_more":false}""") }
        phone.server.on("POST", "community/posts/12/comments") { refused(403, "Sei stato sospeso dalla community.", "FORBIDDEN") }
        val saved = SavedStateHandle()
        val first = opened(phone, saved = saved)
        first.discover(true); first.search("jazz"); settle()
        first.navigate("post/12"); settle()
        first.commentBody("Bozza di commento"); first.replyTo(5)
        first.sendComment(); settle()
        first.askReport("community_post", 12); first.reportNote("Offensivo")

        /* Il sistema chiude l'app: resta lo stato salvato. */
        val second = phone.model("feed", saved)
        val state = second.state.value.saved
        assertEquals(listOf("feed", "post/12"), state.stack)
        assertEquals(CommunityPostForm(5, "Bozza di commento"), state.post)
        assertEquals("l'esito che si stava leggendo", "Sei stato sospeso dalla community.", state.error)
        assertEquals(CommunityReportDraft("community_post", 12, "Offensivo"), state.report)
        assertTrue(state.filters.discover)
        assertEquals("jazz", state.filters.search)
        settle()
        assertTrue("la sezione dov'era si rilegge", second.state.value.section is CommunitySection.Post)
        assertEquals(CommunityPostForm(5, "Bozza di commento"), second.state.value.saved.post)
        assertTrue(second.back()); settle()
        assertEquals("community/feed?page=1&scope=discover&sort=recent&past=0", phone.calls("GET", "community/feed").last().target)
    }

    @Test fun aReportIsSentFromItsDialogAndABlockFromAProfileGoesToFollowers() = screen {
        val phone = member()
        phone.server.on("GET", "community/people/luca") { ok("""{"profile":${profileJson("luca", own = false)},"posts":[],"participations":[${occurrenceJson(21)}],"participations_has_more":true,"venues":[],"has_more":false}""") }
        phone.server.on("GET", "community/followers") { ok("""{"followers":[{"user_id":9,"display_name":"Luca","handle":"luca","avatar_url":null}],"blocks":[{"user_id":11,"display_name":"Iscritto"}],"tab":"followers","following":[],"following_has_more":false,"has_more":false}""") }
        phone.server.on("POST", "community/reports") { invalid("note" to "La nota è troppo lunga.") }
        phone.server.on("POST", "community/people/9/block") { ok("""{"ok":true}""") }
        phone.server.on("DELETE", "community/people/11/block") { ok("""{"ok":true}""") }
        phone.server.on("POST", "community/people/9/follow") { ok("""{"ok":true}""") }
        val model = opened(phone, "profile/luca")
        val page = (model.state.value.section as CommunitySection.Profile).page
        assertEquals(21L, page.participations.single().occurrenceId)
        assertTrue("ci sono altre partecipazioni: la pagina dopo esiste", model.state.value.hasMore)
        assertEquals("community/people/luca?page=1&attendance_page=1&past=0", phone.calls("GET", "community/people/luca").single().target)

        model.follow(9, following = false); settle()
        assertEquals(listOf("POST community/people/9/follow"), phone.changes())

        model.askReport("community_profile", 4); model.reportNote("Profilo falso")
        model.sendReport("spam"); settle()
        assertEquals("La nota è troppo lunga.", model.state.value.errors.field("report.note"))
        assertNotNull("la finestra resta aperta con quello che c'era scritto", model.state.value.saved.report)
        phone.server.on("POST", "community/reports") { ok("""{"ok":true}""") }
        model.sendReport("spam"); model.sendReport("offensive"); settle()
        val reports = phone.calls("POST", "community/reports")
        assertEquals(2, reports.size)
        assertEquals(listOf("community_profile", "4", "spam", "Profilo falso"), listOf("type", "id", "reason", "note").map { reports.last().json().string(it) })
        assertNull(model.state.value.saved.report)
        assertEquals(CommunityStatus.REPORTED, model.state.value.saved.status)

        model.askBlock(9, thenFollowers = true)
        model.confirmBlock(); model.confirmBlock(); settle()
        assertEquals(1, phone.calls("POST", "community/people/9/block").size)
        assertEquals(listOf("profile/luca", "followers"), model.state.value.saved.stack)
        assertEquals("il messaggio del blocco si legge nella sezione dove si arriva", CommunityStatus.BLOCKED, model.state.value.saved.status)
        assertNull(model.state.value.saved.block)
        val relations = (model.state.value.section as CommunitySection.Relations).relations
        assertEquals("luca", relations.followers.single().handle)

        model.navigate("blocks"); settle()
        assertEquals("community/followers?page=1&following_page=1&tab=blocks", phone.calls("GET", "community/followers").last().target)
        model.unblock(11); settle()
        assertEquals(1, phone.calls("DELETE", "community/people/11/block").size)
        assertEquals(CommunityStatus.UNBLOCKED, model.state.value.saved.status)
    }

    /* Difetto trovato: il server manda lo `slug` dei locali abituali, non un `url`; l'app cercava `url` e il tocco non apriva nulla. */
    @Test fun aProfileVenueOpensByItsSlug() {
        val json = FakePhone(network).api.json
        val page = json.decodeFromString(CommunityProfilePage.serializer(),
            """{"profile":${profileJson()},"posts":[],"participations":[],"venues":[{"id":3,"slug":"bar-centrale","name":"Bar Centrale","municipality":"Padova","zone":null,"lat":45.4,"lng":11.87,"is_verified":true}]}""")
        val venue = page.venues.single()
        assertEquals("Bar Centrale", venue.name)
        assertEquals("https://eventi.fabiodalez.it/locali/bar-centrale", communityVenueUrl(venue.slug, "https://eventi.fabiodalez.it/api/v1/"))
        assertNull("senza slug non c'è niente da aprire", communityVenueUrl("", "https://eventi.fabiodalez.it/api/v1/"))
    }

    // ---- verifica WhatsApp

    @Test fun theWhatsappCodeIsAskedConfirmedOrSkipped() = screen {
        val phone = member()
        var challenge = "null"
        phone.server.on("GET", "community/whatsapp") { ok("""{"exempt":false,"available":true,"autofill_available":true,"verified":false,"challenge_id":$challenge}""") }
        phone.server.on("GET", "community/profile") { ok("""{"profile":null,"venue_ids":[],"venues":[],"verified":true,"suggested":{"display_name":"Marta"},"cities":[]}""") }
        phone.server.on("GET", "community/feed") { emptyList }
        phone.server.on("POST", "community/whatsapp") { invalid("phone" to "Scrivi il numero con il prefisso internazionale.") }
        val saved = SavedStateHandle()
        val model = opened(phone, "whatsapp", saved)

        model.whatsapp { it.copy(phone = "+39333") }
        model.sendCode(); settle()
        assertEquals("Scrivi il numero con il prefisso internazionale.", model.state.value.errors.field("whatsapp.phone"))
        assertEquals("un invio fallito chiude il passaggio aperto", listOf("begin", "clear"), handshake.calls)

        phone.server.on("POST", "community/whatsapp") { challenge = "\"sfida-1\""; ok("""{"challenge_id":"sfida-1","expires_at":"2026-12-02T12:10:00+00:00","delivery":"uncertain"}""") }
        model.whatsapp { it.copy(phone = "+393331234567") }
        model.sendCode(); model.sendCode(); settle()
        val sent = phone.calls("POST", "community/whatsapp")
        assertEquals(2, sent.size)
        assertEquals("+393331234567", sent.last().json().string("phone"))
        assertEquals("one_tap", sent.last().json().string("delivery"))
        assertEquals(listOf("begin", "clear", "begin", "bind passaggio-1 sfida-1"), handshake.calls)
        assertEquals("un esito incerto non si dice in verde", CommunityAdvice.WHATSAPP_UNCERTAIN, model.state.value.saved.notice)
        assertNull(model.state.value.saved.status)
        assertEquals("il campo del codice vale per questo invio", "sfida-1", model.state.value.saved.whatsapp.challenge)

        model.autofill("908172")
        assertEquals(CommunityWhatsappForm("+393331234567", "sfida-1", "908172", autofilled = true), model.state.value.saved.whatsapp)
        /* Dopo la morte del processo la verifica riprende dalla stessa sfida, ma il codice non è mai stato scritto nello stato salvato. */
        assertFalse("il codice nello stato salvato", saved.get<String>("community").orEmpty().contains("908172"))
        assertTrue(saved.get<String>("community").orEmpty().contains("sfida-1"))
        assertEquals(CommunityWhatsappForm("+393331234567", "sfida-1"), phone.model("whatsapp", saved).state.value.saved.whatsapp)
        phone.server.on("POST", "community/whatsapp/confirm") { ok("""{"verified":true}""") }
        model.confirmCode(); model.confirmCode(); settle()
        val confirmed = phone.calls("POST", "community/whatsapp/confirm")
        assertEquals(1, confirmed.size)
        assertEquals("sfida-1", confirmed.single().json().string("challenge_id"))
        assertEquals("908172", confirmed.single().json().string("code"))
        assertEquals("clear", handshake.calls.last())
        assertEquals("il guscio rilegge l'account", listOf<CommunityEvent>(CommunityEvent.ProfileSaved), events)
        assertEquals(listOf("whatsapp", "settings"), model.state.value.saved.stack)
        assertEquals(CommunityStatus.SAVED, model.state.value.saved.status)

        /* «Più tardi»: il server ricorda di non riproporla, e si torna alla bacheca. */
        phone.server.on("POST", "community/whatsapp/skip") { ok("""{"prompted":true}""") }
        assertTrue(model.back()); settle()
        model.skipWhatsapp(); settle()
        assertEquals(1, phone.calls("POST", "community/whatsapp/skip").size)
        assertEquals("feed", model.state.value.route)
        assertEquals(2, events.size)
    }

    @Test fun onAPhoneWithoutOneTapTheCodeIsAskedToCopyAndRevokingClosesThePassage() = screen {
        val phone = member()
        handshake.supported = false
        phone.server.on("GET", "community/whatsapp") { ok("""{"exempt":false,"available":true,"autofill_available":true,"verified":true,"challenge_id":null}""") }
        phone.server.on("POST", "community/whatsapp") { ok("""{"challenge_id":"sfida-2","delivery":"sent"}""") }
        phone.server.on("DELETE", "community/whatsapp") { ok("""{"verified":false}""") }
        val model = opened(phone, "whatsapp")
        model.whatsapp { it.copy(phone = "+393331234567") }
        model.sendCode(); settle()
        assertFalse("senza il passaggio il server manda il codice da copiare", "delivery" in phone.calls("POST", "community/whatsapp").single().json())
        assertEquals(listOf("begin"), handshake.calls)
        assertEquals(CommunityStatus.SAVED, model.state.value.saved.status)

        model.whatsapp { it.copy(revokeAsk = true) }
        model.revokeWhatsapp(); settle()
        assertFalse(model.state.value.saved.whatsapp.revokeAsk)
        assertEquals(1, phone.calls("DELETE", "community/whatsapp").size)
        assertEquals("clear", handshake.calls.last())
    }

    // ---- profilo e pubblicazione

    @Test fun theProfileFormStartsFromTheServerChecksTheHandleAndSavesOnce() = screen {
        val phone = member()
        var profile = "null"
        phone.server.on("GET", "community/profile") {
            ok("""{"profile":$profile,"venue_ids":[3],"venues":[{"id":3,"name":"Bar Centrale"},{"id":4,"name":"Teatro"}],"verified":true,"suggested":${if (profile == "null") """{"display_name":"Marta"}""" else "[]"},"cities":[{"id":2,"name":"Padova"}]}""")
        }
        phone.server.on("GET", "community/profile/handle") { call -> if ("handle=marta_r" in call.target) ok("""{"handle":"marta_r","available":true,"reason":null}""") else ok("""{"handle":"x","available":false,"reason":"Questo nome utente è già preso."}""") }
        phone.server.on("POST", "community/profile") { invalid("handle" to "Questo nome utente è già preso.", "city_id" to "Città non valida.") }
        val saved = SavedStateHandle()
        val model = opened(phone, "settings", saved)
        var form = model.state.value.saved.profile
        assertEquals("senza profilo si propone il nome di battesimo, mai il cognome", "Marta", form.name)
        assertEquals("", form.handle)
        assertEquals("members", form.visibility)
        assertEquals(listOf(3L), form.venues)

        model.handle("Marta R!")
        assertEquals("solo minuscole, cifre e trattino basso", "martar", model.state.value.saved.profile.handle)
        model.handle("marta_r")
        advanceTimeBy(CommunityViewModel.HANDLE_PAUSE_MILLIS - 1); runCurrent()
        assertEquals("mentre si scrive non si chiede a ogni lettera", 0, phone.calls("GET", "community/profile/handle").size)
        settle()
        assertEquals(listOf("community/profile/handle?handle=marta_r"), phone.calls("GET", "community/profile/handle").map { it.target })
        assertEquals(UiText.Res(R.string.community_handle_free), model.state.value.handleStatus)

        model.profile { it.copy(bio = "Concerti", visibility = "public", indexable = true, optional = true, venues = listOf(3, 4)) }
        model.saveProfile(); settle()
        assertEquals("Questo nome utente è già preso.", model.state.value.errors.field("profile.handle"))
        assertEquals("Città non valida.", model.state.value.errors.field("profile.city_id"))
        assertEquals(emptyList<CommunityEvent>(), events)
        /* Morte del processo: il modulo e gli errori sotto i campi tornano, e il nome utente si ricontrolla. */
        val reborn = phone.model("settings", saved)
        assertEquals(model.state.value.saved.profile, reborn.state.value.saved.profile)
        assertEquals("Questo nome utente è già preso.", reborn.state.value.errors.field("profile.handle"))
        settle()
        assertEquals("la rilettura non rimette i valori del server sopra quelli scritti", "Concerti", reborn.state.value.saved.profile.bio)

        phone.server.on("POST", "community/profile") { profile = profileJson("marta_r"); ok(profile) }
        model.saveProfile(); model.saveProfile(); settle()
        val sent = phone.calls("POST", "community/profile")
        assertEquals("uno rifiutato e uno riuscito", 2, sent.size)
        val body = sent.last().json()
        assertEquals(listOf("Marta", "marta_r", "Concerti", "public", "true", "false"), listOf("display_name", "handle", "bio", "visibility", "indexable", "remove_avatar").map { body.string(it) })
        assertEquals(2, body["venue_ids"]!!.jsonArray.size)
        assertEquals("«nessuna città» parte come null, non manca: il server deve togliere quella di prima", JsonNull, body["city_id"])
        assertEquals(listOf<CommunityEvent>(CommunityEvent.ProfileSaved), events)
        assertEquals(CommunityStatus.SAVED, model.state.value.saved.status)
        form = model.state.value.saved.profile
        assertEquals("il profilo salvato è cambiato sul server: il modulo riparte da lì", listOf("Marta R.", "marta_r", "Concerti e teatro"), listOf(form.name, form.handle, form.bio))
        assertEquals(2L, form.city)
        assertTrue("quello che non viene dal server (la sezione aperta) resta", form.optional)
    }

    @Test fun aPhotoGoesAsAFormAndAnUnreadableOneIsToldUnderItsButton() = screen {
        val phone = member()
        phone.server.on("GET", "community/profile") { ok("""{"profile":${profileJson()},"venue_ids":[],"venues":[],"verified":true,"suggested":[],"cities":[]}""") }
        phone.server.on("GET", "community/profile/handle") { ok("""{"available":true}""") }
        phone.server.on("POST", "community/profile") { ok(profileJson()) }
        val model = opened(phone, "settings")
        model.profile { it.copy(avatar = "content://foto/rotta") }
        model.saveProfile(); settle()
        assertEquals("Scegli una foto JPG, PNG o WebP fino a 2 MB.", model.state.value.errors.field("profile.avatar"))
        assertEquals("una foto illeggibile non arriva al server", 0, phone.calls("POST", "community/profile").size)

        model.profile { it.copy(avatar = "content://foto/buona", city = 0) }
        model.saveProfile(); settle()
        val upload = phone.calls("POST", "community/profile").single()
        assertTrue(upload.request.body?.contentType().toString().startsWith("multipart/form-data"))
        assertTrue("name=\"avatar\"" in upload.body && "name=\"handle\"" in upload.body && "name=\"city_id\"" in upload.body)
    }

    @Test fun aSavedDateIsPublishedOrKeptPrivate() = screen {
        val phone = member()
        var visibility = "private"
        phone.server.on("GET", "community/saved/21") { ok("""{"visibility":"$visibility","body":null,"intent":"recommend","post_id":null,"access":{"eligible":true,"can_publish":true}}""") }
        phone.server.on("PUT", "community/saved/21") { invalid("body" to "Il testo è troppo lungo.") }
        val saved = SavedStateHandle()
        val model = opened(phone, "save/21", saved)
        assertFalse(model.state.value.saved.publication.public)
        assertTrue((model.state.value.section as CommunitySection.Composer).composer.access.canPublish)

        model.publication { it.copy(public = true, body = "Da non perdere") }
        model.savePublication(); settle()
        assertEquals("Il testo è troppo lungo.", model.state.value.errors.field("publication.body"))
        assertEquals("Da non perdere", phone.model("save/21", saved).state.value.saved.publication.body)

        phone.server.on("PUT", "community/saved/21") { visibility = "public"; ok("""{"post_id":12,"visibility":"public"}""") }
        model.savePublication(); model.savePublication(); settle()
        val sent = phone.calls("PUT", "community/saved/21")
        assertEquals(2, sent.size)
        assertEquals(listOf("public", "Da non perdere", "recommend"), listOf("visibility", "body", "intent").map { sent.last().json().string(it) })
        assertEquals(CommunityStatus.SAVED, model.state.value.saved.status)
    }

    // ---- avvisi

    @Test fun noticesTurnPagesByCursorAndAreMarkedRead() = screen {
        val phone = member()
        phone.server.on("GET", "me/notifications") { call ->
            if ("cursor=" in call.target) ok("""[{"id":"b2","data":{"title":"Vecchio","body":"","url":""},"created_at":"2026-11-01T10:00:00+01:00"}]""", """{"next_cursor":null,"has_more":false,"watermark":77}""")
            else ok("""[{"id":"a1","data":{"title":"Nuovo commento","body":"Luca ha risposto","url":"https://eventi.fabiodalez.it/bacheca/post/12"},"created_at":"2026-12-01T10:00:00+01:00"}]""", """{"next_cursor":"abc=","has_more":true,"watermark":77}""")
        }
        phone.server.on("POST", "me/notifications/read-all") { ok("""{"updated":1}""") }
        val model = opened(phone, "inbox")
        assertEquals("Nuovo commento", (model.state.value.section as CommunitySection.Inbox).notices.data.single().data.title)
        assertTrue(model.state.value.hasMore)

        model.nextPage(); settle()
        assertEquals("me/notifications?limit=30&cursor=abc%3D", phone.calls("GET", "me/notifications").last().target)
        assertEquals(listOf(null, "abc="), model.state.value.saved.cursors)
        assertFalse(model.state.value.hasMore)
        model.previousPage(); settle()
        assertEquals(listOf<String?>(null), model.state.value.saved.cursors)

        model.readAllNotices(); model.readAllNotices(); settle()
        assertEquals(1, phone.calls("POST", "me/notifications/read-all").size)
        assertEquals("77", phone.calls("POST", "me/notifications/read-all").single().json().string("through"))
        assertEquals(CommunityStatus.READ_ALL, model.state.value.saved.status)
    }
}
