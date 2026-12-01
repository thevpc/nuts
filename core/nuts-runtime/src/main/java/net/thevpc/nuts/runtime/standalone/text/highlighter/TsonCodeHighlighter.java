package net.thevpc.nuts.runtime.standalone.text.highlighter;

import net.thevpc.nuts.runtime.standalone.xtra.expr.StringReaderExt;
import net.thevpc.nuts.spi.NCodeHighlighter;
import net.thevpc.nuts.reflect.NScore;
import net.thevpc.nuts.reflect.NScorable;
import net.thevpc.nuts.reflect.NScorableContext;
import net.thevpc.nuts.text.*;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public class TsonCodeHighlighter implements NCodeHighlighter {
    public TsonCodeHighlighter() {
    }

    @Override
    public String id() {
        return "tson";
    }

    @Override
    public NText tokenToText(String text, String nodeType) {
        return NText.ofPlain(text);
    }

    @NScore
    public static int getScore(NScorableContext context) {
        String s = context.criteria();
        if (s == null) {
            return NScorable.DEFAULT_SCORE;
        }
        switch (s) {
            case "tson":
            case "application/tson":
            case "text/tson": {
                return NScorable.DEFAULT_SCORE;
            }
        }
        return NScorable.UNSUPPORTED_SCORE;
    }

    @Override
    public NText stringToText(String text) {
        List<NText> all = new ArrayList<>();
        StringReaderExt ar = new StringReaderExt(text);
        while (ar.hasNext()) {
            switch (ar.peekChar()) {
                case '{':
                case '}':
                case '[':
                case ']':
                case '(':
                case ')':
                case '^':
                case ':': {
                    all.add(NText.ofStyled(String.valueOf(ar.readChar()), NTextStyle.separator()));
                    break;
                }
                case '@': {
                    if (ar.hasNext(1) && isIdentifierStart(ar.peekChar(1))) {
                        all.addAll(Arrays.asList(readAnnotation(ar)));
                    } else {
                        all.add(NText.ofStyled(String.valueOf(ar.readChar()), NTextStyle.separator()));
                    }
                    break;
                }
                case '\'':
                case '"':
                case '`': {
                    all.addAll(Arrays.asList(parseRawString(ar)));
                    break;
                }
                case '¶': {
                    all.addAll(Arrays.asList(parseOneLineString(ar)));
                    break;
                }
                case '0':
                case '1':
                case '2':
                case '3':
                case '4':
                case '5':
                case '6':
                case '7':
                case '8':
                case '9': {
                    all.addAll(Arrays.asList(readNumber(ar)));
                    break;
                }
                case '.':
                case '-':
                case '+': {
                    NText[] d = readNumber(ar);
                    if (d != null) {
                        all.addAll(Arrays.asList(d));
                    } else {
                        all.add(NText.ofStyled(String.valueOf(ar.readChar()), NTextStyle.separator()));
                    }
                    break;
                }
                case '/': {
                    if (ar.peekChars("//")) {
                        all.addAll(Arrays.asList(StringReaderExtUtils.readSlashSlashComments(ar)));
                    } else if (ar.peekChars("/*")) {
                        all.addAll(Arrays.asList(StringReaderExtUtils.readSlashStarComments(ar)));
                    } else {
                        all.add(NText.ofStyled(String.valueOf(ar.readChar()), NTextStyle.separator()));
                    }
                    break;
                }
                default: {
                    if (Character.isWhitespace(ar.peekChar())) {
                        all.addAll(Arrays.asList(StringReaderExtUtils.readSpaces(ar)));
                    } else {
                        NText[] d = readIdentifier(ar);
                        if (d != null) {
                            if (d.length == 1 && d[0].type() == NTextType.PLAIN) {
                                String txt2 = ((NTextPlain) d[0]).value();
                                String s = ar.peekChars(128).replace("\n", " ").replace("\r", " ");
                                String next = "";
                                if (s.matches(" *[(].*")) {
                                    next = "(";
                                } else if (s.matches(" *[{].*")) {
                                    next = "{";
                                } else if (s.matches(" *[\\[].*")) {
                                    next = "[";
                                } else if (s.matches(" *[:].*")) {
                                    next = ":";
                                }
                                NText last = null;
                                for (int i = all.size() - 1; i >= 0; i--) {
                                    NText candidate = all.get(i);
                                    if (candidate.type() == NTextType.PLAIN
                                            && ((NTextPlain) candidate).value().trim().isEmpty()) {
                                        continue;
                                    }
                                    last = candidate;
                                    break;
                                }
                                NTextStyles t = resolveTokenStyle(txt2, next, last);
                                if (t != null) {
                                    d[0] = NText.ofStyled(d[0], t);
                                }
                            }
                            all.addAll(Arrays.asList(d));
                        } else {
                            all.add(NText.ofStyled(String.valueOf(ar.readChar()), NTextStyle.separator()));
                        }
                    }
                    break;
                }
            }
        }
        return NText.ofList(all.toArray(new NText[0]));
    }


    public static String readNumberStr(StringReaderExt ar) {
        ar.mark();
        StringBuilder sb = new StringBuilder();
        if (ar.readString("0u")) {
            sb.append("0u");
            char c = ar.readChar();
            int u = 1;
            switch (c) {
                case '1':
                case '2':
                case '4':
                case '8': {
                    u = Integer.parseInt(String.valueOf(c));
                    sb.append(c);
                    break;
                }
                default: {
                    ar.reset();
                    ar.readChar();
                    return "0";
                }
            }
            c = ar.readChar();
            int radix = 10;
            switch (c) {
                case '_': {
                    sb.append(c);
                    sb.append(ar.readWhile((cc, p) -> (cc >= '0' && cc <= '9') || cc == '_'));
                    break;
                }
                case 'x': {
                    radix = 16;
                    sb.append(c);
                    sb.append(ar.readWhile((cc, p) -> (cc >= '0' && cc <= '9') || (cc >= 'a' && cc <= 'f') || (cc >= 'A' && cc <= 'F') || cc == '_'));
                    break;
                }
                case 'o': {
                    radix = 8;
                    sb.append(c);
                    sb.append(ar.readWhile((cc, p) -> (cc >= '0' && cc <= '7') || cc == '_'));
                    break;
                }
                case 'b': {
                    radix = 2;
                    sb.append(c);
                    sb.append(ar.readWhile((cc, p) -> (cc >= '0' && cc <= '1') || cc == '_'));
                    break;
                }
                default: {
                    if (ar.readString("Max")) {
                        sb.append("Max");
                    } else if (ar.readString("Min")) {
                        sb.append("Min");
                    } else if (ar.readString("Inf")) {
                        sb.append("Inf");
                        return sb.toString();
                    } else if (ar.readString("NaN")) {
                        sb.append("NaN");
                    } else {
                        ar.reset();
                        ar.readChar();
                        return "0";
                    }
                }
            }
        } else if (ar.readString("0x")) {
            sb.append("0x");
            sb.append(ar.readWhile((cc, p) -> (cc >= '0' && cc <= '9') || (cc >= 'a' && cc <= 'f') || (cc >= 'A' && cc <= 'F') || cc == '_'));
        } else if (ar.readString("0b")) {
            sb.append("0b");
            sb.append(ar.readWhile((cc, p) -> (cc >= '0' && cc <= '1') || cc == '_'));
        } else if (ar.readString("0")) {
            sb.append("0");
            sb.append(ar.readWhile((cc, p) -> (cc >= '0' && cc <= '7') || cc == '_'));
        } else {
            sb.append(ar.readWhile((cc, p) -> (cc >= '0' && cc <= '9') || cc == '_' || cc == '-' || cc == '+' || cc == 'e' || cc == 'E' || cc == 'i' || cc == '^' || cc == '.'));
        }

        if (ar.readString("LL")) {
            sb.append("LL");
        } else if (ar.readString("L")) {
            sb.append("L");
        } else if (ar.readString("f")) {
            sb.append("f");
        } else if (ar.readString("F")) {
            sb.append("F");
        }
        if (ar.readString("%")) {
            sb.append("%");
            sb.append(ar.readWhile((cc, p) -> Character.isLetter(cc)));
        } else if (ar.readString("_")) {
            sb.append("_");
            sb.append(ar.readWhile((cc, p) -> Character.isLetter(cc)));
        } else {
            if (sb.toString().matches(".*_[a-zA-Z]+")) {
                sb.append(ar.readWhile((cc, p) -> Character.isLetter(cc)));
            }
        }
        return sb.toString();
    }

    public static NText[] readNumber(StringReaderExt ar) {
        String s = readNumberStr(ar);
        if (s.length() > 0) {
            return new NText[]{
                    NText.ofStyled(s, NTextStyle.number())
            };
        }
        return new NText[0];
    }

    protected NTextStyles resolveTokenStyle(String token, String next, NText last) {
        if ("(".equals(next) || "{".equals(next)) {
            return NTextStyles.of(NTextStyle.primary1());
        }
        if (":".equals(next)) {
            return NTextStyles.of(NTextStyle.primary3());
        }
        if (last != null) {
            String s = last.filteredText();
            if (s.equals(":")) {
                return NTextStyles.of(NTextStyle.primary4());
            }
        }
        switch (token) {
            case "true":
            case "false": {
                return NTextStyles.of(NTextStyle.bool());
            }
            case "null": {
                return NTextStyles.of(NTextStyle.keyword());
            }
        }
        return null;
    }

    protected boolean isIdentifierStart(char c) {
        switch (c) {
            case '$': {
                return true;
            }
        }
        return Character.isJavaIdentifierStart(c);
    }

    protected boolean isJavaIdentifierPart(char c) {
        switch (c) {
            case '$':
            case '-': {
                return true;
            }
        }
        return Character.isJavaIdentifierPart(c);
    }

    private NText[] readIdentifier(StringReaderExt ar) {
        List<NText> all = new ArrayList<>();
        StringBuilder sb = new StringBuilder();
        if (!ar.hasNext() || !isIdentifierStart(ar.peekChar())) {
            return null;
        }
        sb.append(ar.readChar());
        while (ar.hasNext()) {
            char c = ar.peekChar();
            if (c == '-') {
                String cc = ar.peekChars(2);
                if (cc.length() > 1 && isJavaIdentifierPart(cc.charAt(0))) {
                    sb.append(ar.readChar());
                } else {
                    break;
                }
            }
            if (isJavaIdentifierPart(c)) {
                sb.append(ar.readChar());
            } else {
                break;
            }
        }
        all.add(NText.ofPlain(sb.toString()));
        return all.toArray(new NText[0]);
    }

    /**
     * Reads a TSON annotation such as {@code @required} or {@code @range(1, 100)}.
     * Only the annotation name is consumed here; its arguments are highlighted as
     * ordinary TSON tokens on the next iterations.
     */
    protected NText[] readAnnotation(StringReaderExt ar) {
        StringBuilder sb = new StringBuilder();
        sb.append(ar.readChar()); // @
        while (ar.hasNext() && (isJavaIdentifierPart(ar.peekChar()) || ar.peekChar() == '.')) {
            sb.append(ar.readChar());
        }
        return new NText[]{
                NText.ofStyled(sb.toString(), NTextStyle.annotation())
        };
    }

    public NText[] parseOneLineString(StringReaderExt chars) {
        List<NText> all = new ArrayList<>();
        StringBuilder sb = new StringBuilder();
        all.add(NText.ofStyled(String.valueOf(chars.readChar()), NTextStyle.string()));
        while (chars.hasNext()) {
            char c = chars.readChar();
            if (c == '\n') {
                if (sb.length() > 0) {
                    all.add(NText.ofStyled(sb.toString(), NTextStyle.string()));
                    sb.setLength(0);
                }
                all.add(NText.ofPlain("\n"));
                return all.toArray(new NText[0]);
            } else if (c == '\r') {
                if (sb.length() > 0) {
                    all.add(NText.ofStyled(sb.toString(), NTextStyle.string()));
                    sb.setLength(0);
                }
                if (chars.hasNext()) {
                    char c2 = chars.peekChar();
                    if (c2 == '\n') {
                        chars.readChar();
                        all.add(NText.ofPlain("\r\n"));
                    } else {
                        all.add(NText.ofPlain("\r"));
                    }
                }
                return all.toArray(new NText[0]);
            } else {
                sb.append(c);
            }
        }
        if (sb.length() > 0) {
            all.add(NText.ofStyled(sb.toString(), NTextStyle.string()));
            sb.setLength(0);
        }
        return all.toArray(new NText[0]);
    }

    public NText[] parseRawString(StringReaderExt chars) {
        List<NText> all = new ArrayList<>();
        char c0 = chars.peekChar();
        String look = chars.peekChars(1024);
        int n = 0;
        while (n < look.length() && look.charAt(n) == c0) {
            n++;
        }
        if (n == 2) {
            // exactly two quotes = empty string (open + immediately closed)
            all.add(NText.ofStyled(String.valueOf(c0) + String.valueOf(c0), NTextStyle.string()));
            chars.readChar();
            chars.readChar();
            return all.toArray(new NText[0]);
        }
        int N = n == 1 ? 1 : n; // n==1 -> N=1 ; n>=3 -> N=n
        StringBuilder fence = new StringBuilder();
        for (int i = 0; i < N; i++) {
            fence.append((char) chars.readChar());
        }
        all.add(NText.ofStyled(fence.toString(), NTextStyle.string()));
        StringBuilder content = new StringBuilder();
        while (chars.hasNext()) {
            if (chars.peekChar() == c0) {
                String run = chars.peekChars(1024);
                int p = 0;
                while (p < run.length() && run.charAt(p) == c0) {
                    p++;
                }
                if (p == N) {
                    // closing fence
                    if (content.length() > 0) {
                        all.add(NText.ofStyled(content.toString(), NTextStyle.string()));
                        content.setLength(0);
                    }
                    StringBuilder close = new StringBuilder();
                    for (int i = 0; i < N; i++) {
                        close.append((char) chars.readChar());
                    }
                    all.add(NText.ofStyled(close.toString(), NTextStyle.string()));
                    return all.toArray(new NText[0]);
                } else if (p < N) {
                    // literal string content
                    for (int i = 0; i < p; i++) {
                        content.append((char) chars.readChar());
                    }
                } else {
                    // p > N : P-1 quotes are literal content, the last one is the
                    // discarded escape signal; string stays open
                    for (int i = 0; i < p - 1; i++) {
                        content.append((char) chars.readChar());
                    }
                    if (content.length() > 0) {
                        all.add(NText.ofStyled(content.toString(), NTextStyle.string()));
                        content.setLength(0);
                    }
                    all.add(NText.ofStyled(String.valueOf((char) chars.readChar()), NTextStyle.separator()));
                }
            } else {
                content.append((char) chars.readChar());
            }
        }
        if (content.length() > 0) {
            all.add(NText.ofStyled(content.toString(), NTextStyle.string()));
            content.setLength(0);
        }
        return all.toArray(new NText[0]);
    }
}
