package by.bsuir.kyrsach4.connector;

import java.io.IOException;
import java.io.StringReader;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Deque;
import java.util.Set;
import javax.swing.text.MutableAttributeSet;
import javax.swing.text.html.HTML;
import javax.swing.text.html.HTMLEditorKit;
import javax.swing.text.html.parser.ParserDelegator;

final class MastodonText {
    private static final Set<HTML.Tag> BLOCK_TAGS = Set.of(HTML.Tag.P, HTML.Tag.DIV, HTML.Tag.LI,
            HTML.Tag.PRE, HTML.Tag.BLOCKQUOTE, HTML.Tag.TR);

    private MastodonText() {}

    static String plain(String html) {
        var visible = new StringBuilder();
        var hidden = new ArrayDeque<HTML.Tag>();
        try {
            new ParserDelegator().parse(new StringReader(html), new HTMLEditorKit.ParserCallback() {
                @Override
                public void handleStartTag(HTML.Tag tag, MutableAttributeSet attributes, int position) {
                    if (!hidden.isEmpty() || tag == HTML.Tag.SCRIPT || tag == HTML.Tag.STYLE || hasInvisibleClass(attributes)) {
                        hidden.push(tag);
                    } else if (BLOCK_TAGS.contains(tag)) {
                        visible.append(' ');
                    }
                }

                @Override
                public void handleEndTag(HTML.Tag tag, int position) {
                    if (!hidden.isEmpty()) {
                        closeHiddenTag(hidden, tag);
                    } else if (BLOCK_TAGS.contains(tag)) {
                        visible.append(' ');
                    }
                }

                @Override
                public void handleSimpleTag(HTML.Tag tag, MutableAttributeSet attributes, int position) {
                    if (hidden.isEmpty() && tag == HTML.Tag.BR) {
                        visible.append(' ');
                    }
                }

                @Override
                public void handleText(char[] data, int position) {
                    if (hidden.isEmpty()) {
                        visible.append(data);
                    }
                }
            }, true);
        } catch (IOException impossibleForStringReader) {
            throw ConnectorHttp.invalidResponse();
        }
        return visible.toString().replaceAll("[\\s\\p{Z}]+", " ").strip();
    }

    private static boolean hasInvisibleClass(MutableAttributeSet attributes) {
        Object value = attributes.getAttribute(HTML.Attribute.CLASS);
        return value instanceof String classes && Arrays.asList(classes.split("\\s+")).contains("invisible");
    }

    private static void closeHiddenTag(Deque<HTML.Tag> hidden, HTML.Tag tag) {
        if (hidden.contains(tag)) {
            while (!hidden.pop().equals(tag)) {
                // Discard any malformed nested markup inside the hidden element.
            }
        }
    }
}
