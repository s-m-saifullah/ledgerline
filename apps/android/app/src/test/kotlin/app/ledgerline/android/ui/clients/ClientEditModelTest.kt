package app.ledgerline.android.ui.clients

import app.ledgerline.api.CreateContact
import app.ledgerline.api.UpdateContact
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Add and Edit client form as plain functions: what is typed, what is wrong, and what is sent. */
class ClientEditModelTest {
    // ---- the email, as the server's `z.email()` reads it

    @Test
    fun anAddressTheServerAcceptsIsAccepted() {
        for (text in listOf("ana@example.com", "a@b.test", "a+b@example.com", "a_b-c@sub.example.org", "Ana@Example.COM", "o'brien@example.com", "ana@mail.example.com", "ana@1.example.com")) {
            assertTrue(text, isEmail(text))
        }
    }

    @Test
    fun anAddressTheServerRefusesIsRefused() {
        for (text in listOf(
            "", "ana@example", "ana@@example.com", "ana @example.com", "ana@exa mple.com", ".ana@example.com", "ana..b@example.com", "ana.@example.com",
            "ana@a.-b.test", "ana@example.c", "ana@example.com.", "ñ@example.com", "ana@exämple.com", "a@b.c1",
        )) {
            assertFalse("'$text'", isEmail(text))
        }
    }

    @Test
    fun anAddressOfAtMost254CharactersIsAcceptedAndALongerOneIsNot() {
        val tail = "@example.com"
        // The server's limit, written out so a changed constant cannot move both sides of the check.
        assertEquals(254, MaxClientEmail)
        assertTrue(isEmail("a".repeat(254 - tail.length) + tail))
        assertFalse(isEmail("a".repeat(255 - tail.length) + tail))
    }

    // ---- the form

    @Test
    fun aNewFormIsEmptyAndHasNoClientBehindIt() {
        assertEquals(ClientForm(), clientFormFor(null))
        assertNull(clientFormFor(null).editing)
    }

    @Test
    fun anEditFormHasTheClientAsThePhoneHoldsIt() {
        val ana = contact("Ana", phone = "555", email = "ana@example.com", note = "Invoices monthly", version = 4)
        val form = clientFormFor(ana)
        assertEquals("Ana", form.name)
        assertEquals("555", form.phone)
        assertEquals("ana@example.com", form.email)
        assertEquals("Invoices monthly", form.note)
        assertEquals(EditingClient(ana.id, 4, "Ana", "ana@example.com", "555", "Invoices monthly"), form.editing)
    }

    @Test
    fun aClientWithNoDetailsOpensWithEmptyBoxes() {
        val form = clientFormFor(contact("Bo"))
        assertEquals("", form.phone)
        assertEquals("", form.email)
        assertEquals("", form.note)
    }

    @Test
    fun theBoxesTakeNoMoreThanTheServerKeeps() {
        val form = ClientForm()
            .withName("n".repeat(MaxClientName + 5)).withPhone("p".repeat(MaxClientPhone + 5)).withNote("x".repeat(MaxClientNote + 5))
        assertEquals(MaxClientName, form.name.length)
        assertEquals(MaxClientPhone, form.phone.length)
        assertEquals(MaxClientNote, form.note.length)
    }

    @Test
    fun theBoxesTakeWhatIsTyped() {
        val form = ClientForm().withName("Ana").withEmail("ana@example.com").withPhone("555").withNote("Hi")
        assertEquals(ClientForm("Ana", "ana@example.com", "555", "Hi"), form)
    }

    @Test
    fun theEmailBoxIsNotCutShortBecauseACutAddressWouldBeAnotherAddress() {
        assertEquals("a".repeat(MaxClientEmail + 10), ClientForm().withEmail("a".repeat(MaxClientEmail + 10)).email)
    }

    // ---- what is wrong

    @Test
    fun aNameIsNeeded() {
        assertEquals(setOf(ClientProblem.NameMissing), ClientForm().problems())
        assertEquals(setOf(ClientProblem.NameMissing), ClientForm(name = "   ").problems())
        assertEquals(emptySet<ClientProblem>(), ClientForm(name = "Ana").problems())
    }

    @Test
    fun anEmailIsOptionalButMustBeAnAddressWhenGiven() {
        assertEquals(emptySet<ClientProblem>(), ClientForm(name = "Ana", email = "").problems())
        assertEquals(emptySet<ClientProblem>(), ClientForm(name = "Ana", email = "   ").problems())
        assertEquals(emptySet<ClientProblem>(), ClientForm(name = "Ana", email = " ana@example.com ").problems())
        assertEquals(setOf(ClientProblem.EmailInvalid), ClientForm(name = "Ana", email = "ana@").problems())
    }

    @Test
    fun bothProblemsAreSaidTogether() {
        assertEquals(setOf(ClientProblem.NameMissing, ClientProblem.EmailInvalid), ClientForm(email = "x").problems())
    }

    // ---- an add

    @Test
    fun aNewClientSendsItsNameAndOnlyTheDetailsItHas() {
        assertEquals(CreateContact("Ana"), ClientForm(name = "  Ana ").createBody())
        assertEquals(
            CreateContact("Ana", phone = "555", email = "ana@example.com", note = "Hi"),
            ClientForm("Ana", " ana@example.com ", " 555 ", " Hi ").createBody(),
        )
    }

    @Test
    fun aFormWithAProblemHasNoBody() {
        assertNull(ClientForm().createBody())
        assertNull(ClientForm(name = "Ana", email = "x").createBody())
    }

    @Test
    fun anAddIsAlwaysChanged() {
        assertTrue(ClientForm().changed())
    }

    // ---- an edit

    private val ana = contact("Ana", phone = "555", email = "ana@example.com", note = "Hi", version = 4)

    private fun edited(change: (ClientForm) -> ClientForm) = change(clientFormFor(ana))

    @Test
    fun anUntouchedEditIsNotChangedAndSendsNothing() {
        val form = clientFormFor(ana)
        assertFalse(form.changed())
        assertNull(form.updateBody())
    }

    @Test
    fun aSpaceOrACaseOnlyCountsWhereTheServerWouldKeepIt() {
        assertFalse(edited { it.withName(" Ana ") }.changed())
        assertFalse(edited { it.withPhone("555 ") }.changed())
        assertTrue(edited { it.withName("ana") }.changed())
    }

    @Test
    fun anEditSendsEveryDetailAndTheVersionThePhoneHeld() {
        assertEquals(UpdateContact("Anna", "555", "ana@example.com", "Hi", 4), edited { it.withName("Anna") }.updateBody())
        assertEquals(UpdateContact("Ana", "556", "ana@example.com", "Hi", 4), edited { it.withPhone("556") }.updateBody())
        assertEquals(UpdateContact("Ana", "555", "a@example.org", "Hi", 4), edited { it.withEmail("a@example.org") }.updateBody())
        assertEquals(UpdateContact("Ana", "555", "ana@example.com", "Bye", 4), edited { it.withNote("Bye") }.updateBody())
    }

    @Test
    fun anEditSendsTheNameTrimmed() {
        assertEquals(UpdateContact("Anna", "555", "ana@example.com", "Hi", 4), edited { it.withName("  Anna ") }.updateBody())
    }

    @Test
    fun aClearedDetailIsSentAsNothingAndCountsAsAChange() {
        val form = edited { it.withPhone("").withEmail("  ").withNote("") }
        assertTrue(form.changed())
        assertEquals(UpdateContact("Ana", null, null, null, 4), form.updateBody())
    }

    @Test
    fun aDetailAddedToAClientWithNoneIsAChange() {
        val bare = clientFormFor(contact("Bo", version = 2))
        assertFalse(bare.changed())
        assertEquals(UpdateContact("Bo", "555", null, null, 2), bare.withPhone("555").updateBody())
        assertTrue(bare.withNote("x").changed())
    }

    @Test
    fun anEditWithAProblemHasNoBody() {
        assertNull(edited { it.withName("") }.updateBody())
        assertNull(edited { it.withEmail("nope") }.updateBody())
    }

    @Test
    fun anAddHasNoUpdateBodyAndAnEditHasNoCreateBody() {
        assertNull(ClientForm(name = "Ana").updateBody())
        assertEquals(CreateContact("Ana", "555", "ana@example.com", "Hi"), clientFormFor(ana).createBody())
    }
}
