// Adapted from OtpExtractorTest.kt in Essentials, https://github.com/sameerasw/essentials
//
// Copyright (c) 2025 Sameera Sandakelum
//
// Permission is hereby granted, free of charge, to any person obtaining a copy
// of this software and associated documentation files (the "Software"), to deal
// in the Software without restriction, including without limitation the rights
// to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
// copies of the Software, and to permit persons to whom the Software is
// furnished to do so, subject to the following conditions:
//
// The above copyright notice and this permission notice shall be included in all
// copies or substantial portions of the Software.
//
// THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
// IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
// FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
// AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
// LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
// OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
// SOFTWARE.

package dev.luinbytes.dynamicisland.sources.notification

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OtpExtractorTest {
    private fun code(text: String) = OtpExtractor.extract(text)?.value

    @Test
    fun findsCommonEnglishCodes() {
        assertEquals("482913", code("G-482913 is your Google verification code."))
        assertEquals("482913", code("Your WhatsApp code: 482-913. Don't share this code with others"))
        assertEquals("482913", code("Your Uber code is 482 913. Never share this code."))
        assertEquals("4829", code("Use 4829 as your one-time passcode"))
        assertEquals("48291374", code("Microsoft account security code: 48291374"))
        assertEquals("AB12CD", code("Your login code is AB12CD"))
        assertEquals("482913", code("482913 is your Instagram code. Don't share it."))
    }

    @Test
    fun findsSpanishAndPortugueseCodes() {
        assertEquals("482913", code("Tu código de verificación es 482913"))
        assertEquals("739104", code("BBVA: Tu clave de operación es 739104. No la compartas."))
        assertEquals("1234", code("Tu codigo OTP es 1234"))
        assertEquals("552190", code("Seu código de verificação é 552190"))
    }

    @Test
    fun picksCodeOverOtherNumbers() {
        assertEquals("482913", code("Code 482913 for your card ending in 1234"))
        assertEquals("739104", code("Your code is 739104. Purchase of $1,250.00 at Amazon"))
        assertEquals("903311", code("Pedido 12345678: tu código de entrega es 903311"))
        assertEquals("2024", code("Your PIN code 2024"))
    }

    @Test
    fun findsDomainBoundAndShortCodes() {
        assertEquals("123456", code("Your Apple Account code is: 123456. Don't share it with anyone.\n\n@apple.com #123456 %apple.com"))
        assertEquals("847261", code("847261 is your login code\n\n@example.com #847261"))
        assertEquals("FR4NC", code("Your Steam Guard code is FR4NC"))
        assertEquals("X7K2", code("Your verification code: X7K2"))
        assertEquals("592013", code("Tu token de acceso es 592013"))
        assertEquals("4821", code("Tu NIP dinámico es 4821"))
        assertEquals("482913", code("<#> Your App verification code is: 482913 FA+9qCX9VSu"))
    }

    @Test
    fun findsCodesInEmailNotifications() {
        assertEquals("639201", code("Your Slack confirmation code\nConfirm your email address. Your confirmation code is below — enter it in your browser window. 639201"))
        assertEquals("481920", code("481920 is your Microsoft account verification code"))
        assertEquals("773810", code("Verify your sign-in\nHi Isaac, use this code to finish signing in: 773810. It expires in 10 minutes. © 2026 Example Inc."))
        assertNull(code("Your receipt from Example\nThanks for your order 2026-1043. Total $54.20. Use promo code SAVE10 next time"))
    }

    @Test
    fun aCodeWordRightBeforeTheNumberWinsOverAnAccountOrOrderWord() {
        assertEquals("482913", code("Your account code is 482913"))
        assertNull(code("Your account 48291374 was charged. Verification complete"))
        assertNull(code("Your promo code is 4829"))
    }

    @Test
    fun ignoresMessagesWithoutCodes() {
        assertNull(code("Your order #123456 has shipped"))
        assertNull(code("You paid $1234 to Maria"))
        assertNull(code("Meeting moved to 2026, see you there"))
        assertNull(code("Hey, call me at 5551234567"))
        assertNull(code("Code review at 14:30 in room 4"))
        assertNull(code("The code for 2026 changed"))
        assertNull(code("Tu pedido 98765432 está en camino"))
        assertNull(code(""))
    }

    @Test
    fun ignoresAmountsAndDecimalsNearKeywords() {
        assertNull(code("Promo code applied: you saved 1,500.00"))
        assertNull(code("Verification of payment MXN 4500 completed"))
        assertNull(code("Your code discount is 15%"))
        assertNull(code("Do not share your OTP. Txn of 4500 INR on card XX12 at Amazon"))
        assertNull(code("Your code: pay 4500 pesos before Friday"))
        assertEquals("739104", code("OTP 739104 for txn of 4500 INR on card XX12"))
    }

    @Test
    fun aPhoneNumberIsNeverACode() {
        assertEquals("482913", code("482913 is your Chase verification code. Call 800 555 1234"))
        assertEquals("482913", code("482 913 is your verification code. Call +1 (800) 555-1234"))
        assertEquals("482913", code("Your code is 482913. Questions? +44 20 7946 0958"))
        assertNull(code("Please verify your appointment by calling (555) 201-4478"))
        assertNull(code("To verify, call 800.555.1234"))
    }

    @Test
    fun aDiscountCodeIsNotASignInCode() {
        assertNull(code("Use code SAVE20 for 20% off today"))
        assertNull(code("Use code SAVE20 at checkout"))
        assertNull(code("20% off with code SAVE20. Ends tonight"))
        assertEquals("AB12CD", code("Your login code is AB12CD. Get 20% off your next order"))
        assertEquals("482913", code("Enter code 482913 at checkout to pay"))
    }

    @Test
    fun domainBoundNeedsADigit() {
        assertNull(code("Ping alex@acme.com #engineering before the code freeze"))
    }

    @Test
    fun sixAndEightCharacterCodesAreShownInTwoGroups() {
        assertEquals("482 913", OtpCode("482913").shown)
        assertEquals("4829 1374", OtpCode("48291374").shown)
        assertEquals("4829", OtpCode("4829").shown)
        assertEquals("FR4NC", OtpCode("FR4NC").shown)
        assertEquals("1234567", OtpCode("1234567").shown)
    }

    @Test
    fun aColonAfterIsChangesNothing() {
        assertEquals("482913", code("Your account code is: 482913"))
        assertEquals("2024", code("Your PIN code is: 2024"))
        assertEquals("482913", code("Cuenta de Ana, tu código es: 482913"))
    }
}
