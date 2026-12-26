package net.thevpc.nuts.core.test;

import net.thevpc.nuts.core.test.utils.TestUtils;
import net.thevpc.nuts.elem.NElement;
import net.thevpc.nuts.elem.NElementDiagnostic;
import net.thevpc.nuts.elem.NElementFormatter;
import net.thevpc.nuts.elem.NElementReader;
import net.thevpc.nuts.elem.NElementToken;
import net.thevpc.nuts.runtime.standalone.format.tson.parser.NElementTokenImpl;
import net.thevpc.nuts.runtime.standalone.format.tson.parser.NElementTokenType;
import net.thevpc.nuts.runtime.standalone.format.tson.parser.custom.TsonCustomLexer;
import net.thevpc.nuts.text.NContentType;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class TsonSourceRangeTest {

    @BeforeAll
    static void init() {
        TestUtils.openNewMinTestWorkspace();
    }

    private static NElementDiagnostic diagnosticWithMessage(List<NElementDiagnostic> diagnostics, String text) {
        for (NElementDiagnostic diagnostic : diagnostics) {
            if (String.valueOf(diagnostic.message()).contains(text)) {
                return diagnostic;
            }
        }
        throw new AssertionError("missing diagnostic containing [" + text + "]: " + diagnostics);
    }

    private static void assertRange(NElementDiagnostic diagnostic, int start, int end) {
        NElementToken token = diagnostic.token();
        assertNotNull(token, "diagnostic has no token: " + diagnostic);
        assertEquals(start, token.startOffset(), "start offset: " + diagnostic);
        assertEquals(end, token.endOffset(), "end offset: " + diagnostic);
    }

    @Test
    public void lexerTokenOffsetsAreStartOffsets() {
        List<NElementTokenImpl> tokens = new TsonCustomLexer("{ a: \"x\" }").all();
        assertEquals(NElementTokenType.LBRACE, tokens.get(0).type());
        assertEquals(0, tokens.get(0).startOffset());
        assertEquals(1, tokens.get(0).endOffset());

        NElementTokenImpl name = tokens.stream().filter(t -> t.type() == NElementTokenType.NAME).findFirst().get();
        assertEquals(2, name.startOffset());
        assertEquals(3, name.endOffset());

        NElementTokenImpl string = tokens.stream()
                .filter(t -> t.type() == NElementTokenType.DOUBLE_QUOTED_STRING).findFirst().get();
        assertEquals(5, string.startOffset());
        assertEquals(8, string.endOffset());
    }

    @Test
    public void diagnosticsCarryExactRanges() {
        NElement missingBrace = NElementReader.ofTson().read("{ a: 1");
        NElementDiagnostic missingBraceDiag = diagnosticWithMessage(missingBrace.treeDiagnostics(), "missing rbrace");
        assertRange(missingBraceDiag, 0, 1);

        NElement missingValue = NElementReader.ofTson().read("{ a: ");
        List<NElementDiagnostic> missingValueDiags = missingValue.treeDiagnostics();
        assertEquals(2, missingValueDiags.size());
        assertRange(diagnosticWithMessage(missingValueDiags, "missing value after ':'"), 3, 4);
        assertRange(diagnosticWithMessage(missingValueDiags, "missing rbrace"), 0, 1);

        NElement unterminated = NElementReader.ofTson().read("a: \"unterminated");
        assertRange(diagnosticWithMessage(unterminated.treeDiagnostics(), "EOF without closing"), 3, 16);

        NElement unclosedComment = NElementReader.ofTson().read("/* unclosed");
        assertRange(diagnosticWithMessage(unclosedComment.treeDiagnostics(), "Unclosed block comment"), 0, 11);

        NElement missingParen = NElementReader.ofTson().read("foo(1,");
        assertRange(diagnosticWithMessage(missingParen.treeDiagnostics(), "missing rparen"), 3, 4);
    }

    @Test
    public void prettyFormatterPreservesComments() {
        String input = "// header\n{\n  a: 1, // trailing\n  /* block */ b: [1,2,3],\n  // before c\n  c: \"hello\"\n}\n";
        NElement element = NElementReader.ofTson().read(input);
        String formatted = element.format(NContentType.TSON, NElementFormatter.ofPretty()).toString();
        assertTrue(formatted.contains("// header"), formatted);
        assertTrue(formatted.contains("// trailing"), formatted);
        assertTrue(formatted.contains("/* block */"), formatted);
        assertTrue(formatted.contains("// before c"), formatted);
        assertNull(element.treeDiagnostics().isEmpty() ? null : "unexpected diagnostics");
    }
}
