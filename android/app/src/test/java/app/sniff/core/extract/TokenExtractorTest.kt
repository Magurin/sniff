package app.sniff.core.extract

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TokenExtractorTest {

    private companion object {
        const val BONK = "DezXAZ8z7PnrnRJjz3wXBoRgixCa6xjnB7YaB1pPB263"
        const val JUP = "JUPyiwrYJFskUPiHa7hkeR8VUtAeFoSYbKedZNsDvCN"
        const val WIF = "EKpQGSJtjMFqKZ9KQanSqYXRcF8fBopzLHYxdM65zcjm"
        const val SKR = "SKRbvo6Gf7GondiT3BbTfuRDPqLWei4j2Qy2NPGZhW3"
        const val PUMP = "6F7FXDNEXgzgv1XiPti6vj8RsnqDXyCUshN6toSWpump"
        const val PUMP2 = "2HEKZGqeMHbTv94pPzWjeuzaTuyZ9bAaZ2xVrCf1pump"
        const val RAND1 = "C8H4v4c2eA6njjgzvWSrCpLdYg3hWSygoVsi4RkUrzjV"
        const val RAND2 = "4XTm6QXMNgVJqGd2u14BZRce7PoVGrBGV7AHGwhkWqTy"
        const val WALLET = "3fh1VqUoSyHL9rS8GKsqqacwUhR9nLuSxZm2aNgJGrjz"
        const val POOL = "6nJtok8hyuJFGAC2VYfFuoG5TjZkGdQBwhQwJcgn9T7Q"
        const val LEADING_ONE = "1fVsCQarHbb7eF9UcBXXE5vnNRGZks5aW9QAA3A3KnL"

        /** A valid address whose first two characters read as the percent code of a colon. */
        const val STARTS_3A = "3ADiwt2r8zEhuoJ1vC3GXiaC1ruUZAYehYxHihn1qSiA"

        /** 44 base58 characters that decode to 33 bytes: looks like an address, is not one. */
        const val DECODES_TO_33 = "rtACAXgo8c4MkaacXsr7yc4GDJ3r7ZVc2qz5VMgZfZDm"
        const val TX_SIGNATURE =
            "JVZbtXZGmayyHczDvV9T8SVM5jGU5EjLs8zrAnijQAHy9WFp7SyYBjvFBnUZSNTDPM6oQ2NcWVn2RNagKZ58sFy7"

        const val WSOL = "So11111111111111111111111111111111111111112"
        const val USDC = "EPjFWdd5AufqSSqeM2qN1xzybapC8G4wEGGkZwyTDt1v"
        const val USDT = "Es9vMFrzaCERmJfrF4H2FYD4KCoNkY11McCe8BenwNYB"
    }

    private fun x(text: String, own: String? = null) = TokenExtractor.extract(text, own)

    // --- Plain text -------------------------------------------------------------------------

    @Test fun bareAddress() = assertEquals(listOf(BONK), x(BONK))

    @Test fun addressInMiddleOfSentence() = assertEquals(listOf(WIF), x("ape now $WIF before it moons"))

    @Test fun addressAtStartAndEnd() = assertEquals(listOf(JUP, BONK), x("$JUP is old, $BONK too"))

    @Test fun pumpSuffixAddress() = assertEquals(listOf(PUMP), x("new launch CA: $PUMP 🚀"))

    @Test fun leadingOnesAddress() = assertEquals(listOf(LEADING_ONE), x("ca $LEADING_ONE"))

    @Test fun shortestAddressLength() {
        // 32 characters: the all-zero key is blocked, so build one that is not.
        val addr = "1111111111111111111111111111111" + "z"
        assertEquals(32, addr.length)
        assertTrue(TokenExtractor.isAddress(addr))
        assertEquals(listOf(addr), x("see $addr"))
    }

    @Test fun multipleAddressesInOrder() = assertEquals(listOf(RAND1, RAND2, PUMP), x("$RAND1\n$RAND2, $PUMP"))

    @Test fun duplicatesRemoved() = assertEquals(listOf(BONK, WIF), x("$BONK $WIF $BONK\n$BONK"))

    @Test fun addressInParentheses() = assertEquals(listOf(BONK), x("(CA: $BONK)"))

    @Test fun addressInQuotes() = assertEquals(listOf(BONK, WIF), x("\"$BONK\" and '$WIF'"))

    @Test fun addressAfterColonNoSpace() = assertEquals(listOf(SKR), x("CA:$SKR"))

    @Test fun addressBetweenEmoji() = assertEquals(listOf(PUMP2), x("🔥$PUMP2🔥"))

    @Test fun addressWithTrailingPunctuation() = assertEquals(listOf(WIF, BONK), x("$WIF. $BONK!"))

    @Test fun addressInMarkdownCode() = assertEquals(listOf(BONK), x("`$BONK`"))

    @Test fun addressSurroundedByCyrillic() = assertEquals(listOf(BONK), x("адрес: $BONK — бери"))

    @Test fun addressAcrossLinesSplitIsNotExtractedByPlainExtract() =
        assertEquals(emptyList<String>(), x(BONK.take(22) + "\n" + BONK.drop(22)))

    // --- Things that are not addresses ------------------------------------------------------

    @Test fun emptyText() = assertEquals(emptyList<String>(), x(""))

    @Test fun ordinaryText() = assertEquals(emptyList<String>(), x("gm frens, this one is going to the moon, trust me bro"))

    @Test fun truncatedAddressWithEllipsis() = assertEquals(emptyList<String>(), x("CA ${BONK.take(6)}...${BONK.takeLast(4)}"))

    @Test fun truncatedAddressTooShort() = assertEquals(emptyList<String>(), x("CA ${BONK.dropLast(14)}"))

    @Test fun transactionSignatureIsNotAToken() = assertEquals(emptyList<String>(), x("tx $TX_SIGNATURE confirmed"))

    @Test fun transactionSignatureDoesNotHideARealAddress() =
        assertEquals(listOf(WIF), x("tx $TX_SIGNATURE for $WIF"))

    @Test fun decodesTo33BytesRejected() = assertEquals(emptyList<String>(), x("ca $DECODES_TO_33"))

    @Test fun invalidBase58CharacterInsideBreaksIt() {
        // '0' is not base58: the word is not a standalone candidate.
        assertEquals(emptyList<String>(), x(BONK.substring(0, 20) + "0" + BONK.substring(20)))
    }

    @Test fun addressGluedToLettersIsIgnored() = assertEquals(emptyList<String>(), x("xx${BONK}0"))

    @Test fun tooLongBase58Word() = assertEquals(emptyList<String>(), x(BONK + "abc"))

    @Test fun ethereumAddressIgnored() =
        assertEquals(emptyList<String>(), x("eth 0x6982508145454Ce325dDbE47a25d4ec3d2311933 ok"))

    @Test fun hexHashIgnored() =
        assertEquals(emptyList<String>(), x("sha 9f86d081884c7d659a2feaa0c55ad015a3bf4f1b2b0b822cd15d6c15b0f00a08"))

    // --- Blocklist and own wallet -----------------------------------------------------------

    @Test fun wrappedSolBlocked() = assertEquals(emptyList<String>(), x("swap $WSOL"))

    @Test fun stablecoinsBlocked() = assertEquals(listOf(BONK), x("$USDC $USDT $BONK"))

    @Test fun systemProgramsBlocked() = assertEquals(
        emptyList<String>(),
        x("11111111111111111111111111111111 TokenkegQfeZyiNwAJbNbGKPFXCWuBvf9Ss623VQ5DA " +
            "ATokenGPvbdGVxr1b2hvZbsiqW5xWH25efTNsLJA8knL ComputeBudget111111111111111111111111111111"),
    )

    @Test fun ownWalletExcluded() = assertEquals(listOf(BONK), x("send to $WALLET then buy $BONK", own = WALLET))

    @Test fun ownWalletNullOrBlankIsIgnored() {
        assertEquals(listOf(WALLET), x(WALLET, own = null))
        assertEquals(listOf(WALLET), x(WALLET, own = ""))
    }

    @Test fun excludeSet() = assertEquals(listOf(WIF), TokenExtractor.extract("$BONK $WIF", setOf(BONK)))

    @Test fun blocklistEntriesAreValidAddresses() {
        TokenExtractor.BLOCKLIST.forEach { assertTrue(it, TokenExtractor.isAddress(it)) }
    }

    // --- Links ------------------------------------------------------------------------------

    @Test fun pumpFunCoinLink() = assertEquals(listOf(PUMP), x("check https://pump.fun/coin/$PUMP"))

    @Test fun pumpFunShortLinkNoScheme() = assertEquals(listOf(PUMP), x("pump.fun/$PUMP"))

    @Test fun pumpFunProfileIsAWallet() = assertEquals(emptyList<String>(), x("https://pump.fun/profile/$WALLET"))

    @Test fun dexscreenerPairLink() = assertEquals(listOf(POOL), x("https://dexscreener.com/solana/$POOL"))

    @Test fun dexscreenerOtherChainIgnored() = assertEquals(emptyList<String>(), x("https://dexscreener.com/base/$RAND1"))

    @Test fun birdeyeTokenLink() = assertEquals(listOf(WIF), x("https://birdeye.so/token/$WIF?chain=solana"))

    @Test fun birdeyeOtherChainIgnored() = assertEquals(emptyList<String>(), x("https://birdeye.so/token/$RAND1?chain=sui"))

    @Test fun birdeyeProfileIsAWallet() = assertEquals(emptyList<String>(), x("https://birdeye.so/profile/$WALLET?chain=solana"))

    @Test fun geckoTerminalPoolLink() = assertEquals(listOf(POOL), x("https://www.geckoterminal.com/solana/pools/$POOL"))

    @Test fun geckoTerminalTokenLink() = assertEquals(listOf(BONK), x("geckoterminal.com/solana/tokens/$BONK"))

    @Test fun solscanTokenLink() = assertEquals(listOf(BONK), x("https://solscan.io/token/$BONK"))

    @Test fun solscanAccountIsNotAToken() = assertEquals(emptyList<String>(), x("https://solscan.io/account/$WALLET"))

    @Test fun solscanAccountRejectedEvenWhenRepeatedAsText() =
        assertEquals(listOf(BONK), x("dev wallet https://solscan.io/account/$WALLET ($WALLET) bought $BONK"))

    @Test fun solscanTxIgnored() = assertEquals(emptyList<String>(), x("https://solscan.io/tx/$TX_SIGNATURE"))

    @Test fun jupiterSwapPathSkipsSol() = assertEquals(listOf(WIF), x("https://jup.ag/swap/SOL-$WIF"))

    @Test fun jupiterSwapQueryPrefersBuy() =
        assertEquals(listOf(BONK, RAND1), x("https://jup.ag/swap?sell=$RAND1&buy=$BONK"))

    @Test fun jupiterTokensPage() = assertEquals(listOf(JUP), x("jup.ag/tokens/$JUP"))

    @Test fun gmgnTokenLink() = assertEquals(listOf(PUMP), x("https://gmgn.ai/sol/token/$PUMP"))

    @Test fun gmgnReferralPrefix() = assertEquals(listOf(PUMP), x("https://gmgn.ai/sol/token/abcd1234_$PUMP"))

    @Test fun gmgnAddressIsAWallet() = assertEquals(emptyList<String>(), x("https://gmgn.ai/sol/address/$WALLET"))

    @Test fun photonPoolLink() = assertEquals(listOf(POOL), x("https://photon-sol.tinyastro.io/en/lp/$POOL?handle=abc"))

    @Test fun raydiumSwapPrefersOutput() =
        assertEquals(listOf(SKR), x("https://raydium.io/swap/?inputMint=sol&outputMint=$SKR"))

    @Test fun raydiumWithWsolInput() =
        assertEquals(listOf(BONK), x("https://raydium.io/swap/?inputMint=$WSOL&outputMint=$BONK"))

    @Test fun linkAndPlainSameAddressDeduped() = assertEquals(listOf(PUMP), x("$PUMP https://pump.fun/coin/$PUMP"))

    @Test fun lookalikeHostNotTreatedAsKnown() =
        // Not solscan.io, so its /account/ path does not reject the address.
        assertEquals(listOf(WALLET), x("https://notsolscan.io/account/$WALLET"))

    @Test fun unknownSiteLinkStillYieldsAddress() = assertEquals(listOf(BONK), x("https://example.com/t/$BONK"))

    @Test fun telegramBotStartParam() = assertEquals(listOf(PUMP), x("https://t.me/some_bot?start=ref_x_ca_$PUMP"))

    @Test fun linksAndTextMixedOrder() =
        assertEquals(listOf(RAND1, WIF, BONK), x("$RAND1 then https://birdeye.so/token/$WIF and $BONK"))

    // --- Percent-encoded links --------------------------------------------------------------

    @Test fun phantomBrowseDeeplinkCarriesAPumpLink() =
        assertEquals(
            listOf(PUMP),
            x("https://phantom.app/ul/browse/https%3A%2F%2Fpump.fun%2Fcoin%2F$PUMP?ref=https%3A%2F%2Fpump.fun"),
        )

    @Test fun telegramShareLinkCarriesADexscreenerLink() =
        assertEquals(listOf(POOL), x("https://t.me/share/url?url=https%3A%2F%2Fdexscreener.com%2Fsolana%2F$POOL&text=ape"))

    @Test fun tweetIntentTextWithEncodedSpace() =
        // "%20" right before the address: undecoded, the "20" reads as part of the word.
        assertEquals(listOf(BONK), x("https://x.com/intent/tweet?text=CA%3A%20$BONK"))

    @Test fun encodedSolscanAccountIsStillAWallet() =
        assertEquals(emptyList<String>(), x("https%3A%2F%2Fsolscan.io%2Faccount%2F$WALLET"))

    @Test fun percentCodesAreCaseInsensitive() =
        assertEquals(listOf(PUMP), x("https%3a%2f%2fpump.fun%2fcoin%2f$PUMP"))

    @Test fun aPlainPercentSignIsLeftAlone() {
        assertEquals(listOf(BONK), x("100%$BONK"))
        assertEquals(listOf(BONK), x("up 300% today: $BONK"))
        assertEquals("100%$BONK", TokenExtractor.decodePercent("100%$BONK"))
    }

    @Test fun aPercentageRightBeforeAnAddressThatStartsLikeACode() {
        // "%3A" and "%3f" here are a percent sign and the first two characters of the address.
        assertEquals(listOf(STARTS_3A), x("up 300%$STARTS_3A"))
        assertEquals("up 300%$STARTS_3A", TokenExtractor.decodePercent("up 300%$STARTS_3A"))
        assertEquals(listOf(WALLET), x("already +100%$WALLET lfg"))
        // After a number too, a code with more than an address behind it is still a code.
        assertEquals(listOf(BONK), x("https://x.com/intent/tweet?text=top10%3A$BONK"))
        assertEquals(listOf(STARTS_3A), x("https://x.com/intent/tweet?text=top10%3A$STARTS_3A"))
        assertEquals(listOf(STARTS_3A), x("https://x.com/intent/tweet?text=x100%20$STARTS_3A"))
        // No number before the sign: an encoded colon, as before.
        assertEquals("CA:${STARTS_3A.drop(2)}", TokenExtractor.decodePercent("CA%$STARTS_3A"))
    }

    @Test fun decodePercentTouchesOnlyTheListedCodes() {
        assertEquals("a/b:c?d=e&f#g h i j", TokenExtractor.decodePercent("a%2Fb%3Ac%3Fd%3De%26f%23g%20h%0Ai%0Dj"))
        // One pass: a doubly encoded code is decoded once by the browser, not here.
        assertEquals("%253A %41 %", TokenExtractor.decodePercent("%253A %41 %"))
        assertEquals("no codes", TokenExtractor.decodePercent("no codes"))
    }

    // --- Limits and OCR ---------------------------------------------------------------------

    @Test fun resultsCapped() {
        val many = (1..15).map { i -> "1111111111111111111111111111111" + "23456789ABCDEFGH"[i] }
        many.forEach { assertTrue(it, TokenExtractor.isAddress(it)) }
        assertEquals(TokenExtractor.MAX_RESULTS, x(many.joinToString(" ")).size)
    }

    @Test fun ocrRejoinsWrappedAddress() =
        assertEquals(listOf(BONK), TokenExtractor.extractFromOcr("CA:\n" + BONK.take(23) + "\n" + BONK.drop(23) + "\nbuy"))

    @Test fun ocrKeepsPlainAddresses() = assertEquals(listOf(WIF), TokenExtractor.extractFromOcr("Token $WIF"))

    @Test fun ocrDoesNotJoinFullAddressWithNextWord() =
        assertEquals(listOf(WIF), TokenExtractor.extractFromOcr("$WIF\npump"))

    @Test fun ocrRespectsOwnWallet() =
        assertEquals(emptyList<String>(), TokenExtractor.extractFromOcr(WALLET.take(20) + "\n" + WALLET.drop(20), WALLET))

    // --- Base58 -----------------------------------------------------------------------------

    @Test fun decodeRejectsNonAlphabet() {
        assertNull(TokenExtractor.decodeBase58("0OIl"))
        assertNull(TokenExtractor.decodeBase58("abc€"))
    }

    @Test fun decodeLeadingOnesAreZeroBytes() {
        val bytes = TokenExtractor.decodeBase58("11111111111111111111111111111111")!!
        assertEquals(32, bytes.size)
        assertTrue(bytes.all { it == 0.toByte() })
    }

    @Test fun decodeKnownValue() {
        // "2g" = 58 + 39 = 97... base58("a") = "2g".
        assertEquals("a", String(TokenExtractor.decodeBase58("2g")!!))
    }

    @Test fun isAddressLengthBounds() {
        assertFalse(TokenExtractor.isAddress(BONK.take(31)))
        assertFalse(TokenExtractor.isAddress(BONK + "1"))
        assertTrue(TokenExtractor.isAddress(BONK))
    }
}
