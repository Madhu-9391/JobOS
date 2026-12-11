package com.jobos.discovery.normalize;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class HtmlTextTest {

    @Test
    void tagsAreRemovedAndTheStructureOfListsAndParagraphsSurvives() {
        String text = HtmlText.toPlain("<h2>Role</h2><p>Build <b>things</b>.</p><ul><li>Java</li><li>Spring</li></ul>", 1000);

        assertFalse(text.contains("<"));
        assertTrue(text.contains("Build things."));
        assertTrue(text.contains("- Java"));
        assertTrue(text.contains("- Spring"));
        assertTrue(text.contains("\n"));
    }

    @Test
    void inlineTagsNeverSplitWordsOrDetachPunctuation() {
        assertEquals("Build things.", HtmlText.toPlain("Build <b>things</b>.", 1000));
        assertEquals("JavaScript and C++", HtmlText.toPlain("Java<b>Script</b> and <i>C++</i>", 1000));
        assertEquals("see the docs now", HtmlText.toPlain("see the <a href=\"x\">docs</a> <span>now</span>", 1000));
        assertEquals("a b", HtmlText.toPlain("<table><tr><td>a</td><td>b</td></tr></table>", 1000));   // cells stay apart
    }

    @Test
    void scriptAndStyleBlocksAreRemovedWithTheirContents() {
        String text = HtmlText.toPlain("before<script>alert('x')</script>middle<style>.a{color:red}</style>after", 1000);

        assertEquals("before middle after", text.replaceAll("\\s+", " "));
        assertFalse(text.contains("alert"));
        assertFalse(text.contains("color"));
    }

    @Test
    void hostileMarkupLeavesOnlyItsHarmlessText() {
        assertEquals("", HtmlText.toPlain("<img src=x onerror=alert(1)>", 1000));
        assertEquals("click", HtmlText.toPlain("<a href=\"javascript:alert(1)\">click</a>", 1000));
        assertEquals("hi", HtmlText.toPlain("<div onclick=\"steal()\">hi</div>", 1000));
    }

    @Test
    void entitiesAreDecodedIncludingNumericOnesAndUnknownOnesAreLeftAlone() {
        String text = HtmlText.toPlain("Tom &amp; Jerry &#65;&#x42; a&nbsp;b &madeup; &#99999999;", 1000);

        assertEquals("Tom & Jerry AB a b &madeup; &#99999999;", text);
    }

    @Test
    void encodedMarkupBecomesLiteralTextNotMarkup() {
        // Decoded after the tags are stripped, so "&lt;b&gt;" is the three characters <b>, never a tag to strip or interpret.
        assertEquals("<b>bold</b>", HtmlText.toPlain("&lt;b&gt;bold&lt;/b&gt;", 1000));
    }

    @Test
    void whitespaceIsTidiedControlCharactersDropped() {
        String text = HtmlText.toPlain("a   b\t\tc\r\n\r\n\r\n\r\nd\u0000\u0007e", 1000);

        assertEquals("a b c\n\nde", text);
    }

    @Test
    void theResultIsCappedAtTheRequestedLength() {
        assertEquals(10, HtmlText.toPlain("x".repeat(500), 10).length());
    }

    @Test
    void nothingInNothingOut() {
        assertEquals("", HtmlText.toPlain(null, 100));
        assertEquals("", HtmlText.toPlain("   ", 100));
        assertEquals("", HtmlText.toPlain("<p></p>", 100));
    }
}
