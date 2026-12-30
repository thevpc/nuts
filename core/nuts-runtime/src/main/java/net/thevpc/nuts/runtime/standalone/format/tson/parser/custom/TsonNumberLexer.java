package net.thevpc.nuts.runtime.standalone.format.tson.parser.custom;

import java.io.ByteArrayInputStream;
import java.io.Reader;
import java.io.StringReader;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.*;

import net.thevpc.nuts.elem.*;
import net.thevpc.nuts.io.NInputStreamProvider;
import net.thevpc.nuts.io.NPositionedCharReader;
import net.thevpc.nuts.io.NReaderProvider;
import net.thevpc.nuts.math.NBigComplex;
import net.thevpc.nuts.math.NDoubleComplex;
import net.thevpc.nuts.math.NFloatComplex;
import net.thevpc.nuts.runtime.standalone.elem.item.*;
import net.thevpc.nuts.runtime.standalone.format.tson.parser.NElementLineImpl;
import net.thevpc.nuts.runtime.standalone.format.tson.parser.NElementLineUtils;
import net.thevpc.nuts.runtime.standalone.format.tson.parser.NElementTokenImpl;
import net.thevpc.nuts.runtime.standalone.format.tson.parser.NElementTokenType;
import net.thevpc.nuts.text.NMsg;
import net.thevpc.nuts.text.NNewLineMode;
import net.thevpc.nuts.util.*;

final class TsonNumberLexer {
    private final NPositionedCharReader reader;

    TsonNumberLexer(NPositionedCharReader reader) {
        this.reader = reader;
    }

    NElementTokenImpl continueReadNumber() {
        int line = reader.line();
        int column = reader.column();
        long pos = reader.pos();
        StringBuilder image = new StringBuilder();

        // 1. Handle Leading Sign (Unary)
        int first = reader.peek();
        if (first == '-' || first == '+') {
            image.append((char) reader.read());
        }

        // 2. NOW check for Special vs Normal
        int p = reader.peek();
        if (p == '0') {
            int next = reader.peekAt(1);
            ConstAndType constantName = getConstantName(1);
            if (constantName != null) {
                // image already has the sign +/-
                image.append((char) reader.read()); // '0'
                image.append(reader.read(constantName.image.length()));
                TSONNumberInfo info = new TSONNumberInfo();
                info.specialNumber = true;
                info.specialConst = true;
                // Capture Keyword (max, min, pinf, ninf, nan)
                info.baseValue = constantName.constName.toLowerCase();
                if (constantName.namedSize != null) {
                    info.unsignedNumber = constantName.namedSize.floatingNumber;
                    info.floatingNumber = constantName.namedSize.floating;
                    info.bits = constantName.namedSize.bits; // BigNum
                }
                info.suffix = consumeSuffix(image);

                info.numberLayout = NNumberLayout.DECIMAL;
                NNumberElement v = applyConstantValue(info, image);
                if (v != null) {
                    return new NElementTokenImpl(image.toString(), NElementTokenType.NUMBER,
                            image.toString(), 0, line, column, pos, v, null);
                }
                return new NElementTokenImpl(image.toString(), NElementTokenType.NUMBER,
                        image.toString(), 0, line, column, pos, new DefaultNNumberElement(
                        NElementType.INT, 0), null);
            }
            if (next == 's' || next == 'u' || next == 'f') {
                // this is zero then size : 0f32, 0s8
                NamedSize ns = getSize(1, true);
                if (ns != null) {
                    image.append((char) reader.read()); // '0'
                    image.append(reader.read(ns.image.length()));

                    TSONNumberInfo info = new TSONNumberInfo();
                    info.specialNumber = false;
                    info.specialConst = false;
                    // Capture Keyword (max, min, pinf, ninf, nan)
                    info.baseValue = "0";
                    info.unsignedNumber = ns.floatingNumber;
                    info.floatingNumber = ns.floating;
                    info.bits = ns.bits; // BigNum
                    info.suffix = consumeSuffix(image);
                    info.numberLayout = NNumberLayout.DECIMAL;

                    return applyZeroValue(info, image, line, column, pos);
                }
            }
        }
        // 3. Normal Number Path (Decimal, Hex, Complex)
        return readNormalNumber(image, line, column, pos);
    }


    private static class NamedSize {
        String image;
        TSONBits bits;
        boolean floatingNumber;
        boolean floating;

        public NamedSize(String image, TSONBits bits, boolean floatingNumber, boolean floating) {
            this.image = image;
            this.bits = bits;
            this.floatingNumber = floatingNumber;
            this.floating = floating;
        }
    }

    private static class ConstAndType {
        String image;
        String constName;
        NamedSize namedSize;

        public ConstAndType(String image, String constName, NamedSize namedSize) {
            this.image = image;
            this.constName = constName;
            this.namedSize = namedSize;
        }
    }

    private NamedSize getSize(int offset, boolean acceptBig) {
        int c0 = reader.peekAt(offset);
        int o = 0;
        StringBuilder sb = new StringBuilder();
        if (c0 == '_') {
            sb.append((char) c0);
            offset++;
            c0 = reader.peekAt(offset);
        }
        if (c0 == 'u' || c0 == 's' || c0 == 'f') {
            sb.append((char) c0);
            int c1 = reader.peekAt(offset + 1);
            sb.append((char) c1);
            int c2 = reader.peekAt(offset + 2);
            switch (c1) {
                case 'N': {
                    if (acceptBig) {
                        sb.append((char) c2);
                        return new NamedSize(
                                sb.toString(),
                                TSONBits.BIG,
                                c0 == 'u',
                                c0 == 'f'
                        );
                    }
                    return null;
                }
                case '8': {
                    if (c2 < '0' || c2 > '9') {
                        return new NamedSize(
                                sb.toString(),
                                TSONBits.S8,
                                c0 == 'u',
                                c0 == 'f'
                        );
                    }
                    return null;
                }
                case '1': {
                    if (c2 == '6') {
                        int c3 = reader.peekAt(offset + 3);
                        if (c3 < '0' || c3 > '9') {
                            sb.append((char) c2);
                            return new NamedSize(
                                    sb.toString(),
                                    TSONBits.S16,
                                    c0 == 'u',
                                    c0 == 'f'
                            );
                        }
                    }
                    return null;
                }
                case '3': {
                    if (c2 == '2') {
                        int c3 = reader.peekAt(offset + 3);
                        if (c3 < '0' || c3 > '9') {
                            sb.append((char) c2);
                            return new NamedSize(
                                    sb.toString(),
                                    TSONBits.S32,
                                    c0 == 'u',
                                    c0 == 'f'
                            );
                        }
                    }
                    return null;
                }
                case '6': {
                    if (c2 == '4') {
                        int c3 = reader.peekAt(offset + 3);
                        if (c3 < '0' || c3 > '9') {
                            sb.append((char) c2);
                            return new NamedSize(
                                    sb.toString(),
                                    TSONBits.S64,
                                    c0 == 'u',
                                    c0 == 'f'
                            );
                        }
                    }
                    return null;
                }
            }
        }
        return null;
    }

    private ConstAndType getConstantName(int offset0) {
        int offset = offset0;
        int c0 = reader.peekAt(offset);
        if (c0 == '_') {
            offset++;
        }
        int c1 = reader.peekAt(offset + 1);
        int c2 = reader.peekAt(offset + 2);
        int c3 = reader.peekAt(offset + 3);
        switch (c0) {
            case 'm':
            case 'M': {
                if (
                        (c1 == 'a' || c1 == 'A') && (c2 == 'x' || c2 == 'X')
                                ||
                                (c1 == 'i' || c1 == 'I') && (c2 == 'n' || c2 == 'N')
                ) {
                    NamedSize nsize = getSize(offset + 3, false);
                    if (nsize != null) {
                        return new ConstAndType(
                                reader.peek(offset0, offset + 2 + nsize.image.length()),
                                new String(new char[]{(char) c0, (char) c1, (char) c2}),
                                nsize
                        );
                    }
                    if (c3 <= 0 || c3 == '_') {
                        return new ConstAndType(
                                reader.peek(offset0, offset + 2),
                                new String(new char[]{(char) c0, (char) c1, (char) c2}),
                                nsize
                        );
                    }
                    return null;
                }
                break;
            }
            case 'p':
            case 'P': {
                if ((c1 == 'i' || c1 == 'I') && (c2 == 'n' || c2 == 'N') && (c3 == 'f' || c3 == 'F')) {
                    NamedSize nsize = getSize(offset + 4, false);
                    if (nsize != null) {
                        return new ConstAndType(
                                reader.peek(offset0, offset + 3 + nsize.image.length()),
                                new String(new char[]{(char) c0, (char) c1, (char) c2, (char) c3}),
                                nsize
                        );
                    }
                    int c4 = reader.peekAt(offset + 4);
                    if (c4 <= 0 || c4 == '_') {
                        return new ConstAndType(
                                reader.peek(offset0, offset + 3),
                                new String(new char[]{(char) c0, (char) c1, (char) c2, (char) c3}),
                                nsize
                        );
                    }
                }
                break;
            }
            case 'n':
            case 'N': {
                if ((c1 == 'i' || c1 == 'I') && (c2 == 'n' || c2 == 'N') && (c3 == 'f' || c3 == 'F')) {
                    NamedSize nsize = getSize(offset + 4, false);
                    if (nsize != null) {
                        return new ConstAndType(
                                reader.peek(offset0, offset + 3 + nsize.image.length()),
                                new String(new char[]{(char) c0, (char) c1, (char) c2, (char) c3}),
                                nsize
                        );
                    }
                    int c4 = reader.peekAt(offset + 4);
                    if (c4 <= 0 || c4 == '_') {
                        return new ConstAndType(
                                reader.peek(offset0, offset + 3),
                                new String(new char[]{(char) c0, (char) c1, (char) c2, (char) c3}),
                                nsize
                        );
                    }
                }
                if ((c1 == 'a' || c1 == 'A') && (c2 == 'n' || c2 == 'N')) {
                    NamedSize nsize = getSize(offset + 3, false);
                    if (nsize != null) {
                        return new ConstAndType(
                                reader.peek(offset0, offset + 2 + nsize.image.length()),
                                new String(new char[]{(char) c0, (char) c1, (char) c2}),
                                nsize
                        );
                    }
                    if (c3 <= 0 || c3 == '_') {
                        return new ConstAndType(
                                reader.peek(offset0, offset + 2),
                                new String(new char[]{(char) c0, (char) c1, (char) c2}),
                                nsize
                        );
                    }
                    return null;
                }
                break;
            }
        }
        return null;
    }

    private NElementTokenImpl applyZeroValue(TSONNumberInfo info, StringBuilder image, int line, int col, long pos) {
        if (info.baseValue == null) {
            // This was the old 0s32 style (no constant name)
            // We'll treat it as 0
            if (info.unsignedNumber) {
                switch (info.bits) {
                    case S8:
                        return new NElementTokenImpl(image.toString(), NElementTokenType.NUMBER,
                                image.toString(), 0, line, col, pos,
                                new DefaultNNumberElement(NElementType.UBYTE, (short) 0, NNumberLayout.DECIMAL, "", image.toString(), null, null, null)
                                , null);
                    case S16:
                        return new NElementTokenImpl(image.toString(),
                                NElementTokenType.NUMBER,
                                image.toString(), 0, line, col, pos,
                                new DefaultNNumberElement(NElementType.USHORT, 0, NNumberLayout.DECIMAL, "", image.toString(), null, null, null)
                                , null);
                    case S32:
                        return new NElementTokenImpl(image.toString(),
                                NElementTokenType.NUMBER,
                                image.toString(), 0, line, col, pos,
                                new DefaultNNumberElement(NElementType.UINT, 0L, NNumberLayout.DECIMAL, "", image.toString(), null, null, null)
                                , null);
                    case S64:
                        return new NElementTokenImpl(image.toString(),
                                NElementTokenType.NUMBER,
                                image.toString(), 0, line, col, pos,
                                new DefaultNNumberElement(NElementType.ULONG, BigInteger.ZERO, NNumberLayout.DECIMAL, "", image.toString(), null, null, null)
                                , null);
                }
            } else {
                switch (info.bits) {
                    case S8:
                        return new NElementTokenImpl(image.toString(), NElementTokenType.NUMBER,
                                image.toString(), 0, line, col, pos,
                                new DefaultNNumberElement(NElementType.BYTE, (byte) 0, NNumberLayout.DECIMAL, "", image.toString(), null, null, null)
                                , null);
                    case S16:
                        return new NElementTokenImpl(image.toString(), NElementTokenType.NUMBER,
                                image.toString(), 0, line, col, pos,
                                new DefaultNNumberElement(NElementType.SHORT, (short) 0, NNumberLayout.DECIMAL, "", image.toString(), null, null, null)
                                , null);
                    case S32:
                        return new NElementTokenImpl(image.toString(), NElementTokenType.NUMBER,
                                image.toString(), 0, line, col, pos,
                                new DefaultNNumberElement(NElementType.INT, 0, NNumberLayout.DECIMAL, "", image.toString(), null, null, null)
                                , null);
                    case S64:
                        return new NElementTokenImpl(image.toString(), NElementTokenType.NUMBER,
                                image.toString(), 0, line, col, pos,
                                new DefaultNNumberElement(NElementType.LONG, 0L, NNumberLayout.DECIMAL, "", image.toString(), null, null, null)
                                , null);
                    case BIG:
                        return new NElementTokenImpl(image.toString(), NElementTokenType.NUMBER,
                                image.toString(), 0, line, col, pos,
                                new DefaultNNumberElement(NElementType.BIG_INT, BigInteger.ZERO, NNumberLayout.DECIMAL, "", image.toString(), null, null, null)
                                , null);
                }
            }
        }
        throw new NUnexpectedException(NMsg.ofC("should never happen"));
    }

    private NNumberElement applyConstantValue(TSONNumberInfo info, StringBuilder image) {
        String name = info.baseValue;
        if (info.floatingNumber) {
            if (info.bits == TSONBits.S32) {
                switch (name) {
                    case "max":
                        return new DefaultNNumberElement(
                                NElementType.FLOAT,
                                Float.MAX_VALUE,
                                info.numberLayout,
                                info.suffix,
                                image.toString(), null, null, null
                        );
                    case "min":
                        return new DefaultNNumberElement(
                                NElementType.FLOAT,
                                Float.MIN_VALUE,
                                info.numberLayout,
                                info.suffix,
                                image.toString(), null, null, null
                        );
                    case "pinf":
                        return new DefaultNNumberElement(
                                NElementType.FLOAT,
                                Float.POSITIVE_INFINITY,
                                info.numberLayout,
                                info.suffix,
                                image.toString(), null, null, null
                        );
                    case "ninf":
                        return new DefaultNNumberElement(
                                NElementType.FLOAT,
                                Float.NEGATIVE_INFINITY,
                                info.numberLayout,
                                info.suffix,
                                image.toString(), null, null, null
                        );
                    case "nan":
                        return new DefaultNNumberElement(
                                NElementType.FLOAT,
                                Float.NaN,
                                info.numberLayout,
                                info.suffix,
                                image.toString(), null, null, null
                        );
                }
            } else {
                switch (name) {
                    case "max":
                        return new DefaultNNumberElement(
                                NElementType.DOUBLE,
                                Double.MAX_VALUE,
                                info.numberLayout,
                                info.suffix,
                                image.toString(), null, null, null
                        );
                    case "min":
                        return new DefaultNNumberElement(
                                NElementType.DOUBLE,
                                Double.MIN_VALUE,
                                info.numberLayout,
                                info.suffix,
                                image.toString(), null, null, null
                        );
                    case "pinf":
                        return new DefaultNNumberElement(
                                NElementType.DOUBLE,
                                Double.POSITIVE_INFINITY,
                                info.numberLayout,
                                info.suffix,
                                image.toString(), null, null, null
                        );
                    case "ninf":
                        return new DefaultNNumberElement(
                                NElementType.DOUBLE,
                                Double.NEGATIVE_INFINITY,
                                info.numberLayout,
                                info.suffix,
                                image.toString(), null, null, null
                        );
                    case "nan":
                        return new DefaultNNumberElement(
                                NElementType.DOUBLE,
                                Double.NaN,
                                info.numberLayout,
                                info.suffix,
                                image.toString(), null, null, null
                        );
                }
            }
        }

        if (info.unsignedNumber) {
            switch (info.bits) {
                case S8: {
                    if ("max".equals(name) || "pinf".equals(name)) {
                        return new DefaultNNumberElement(
                                NElementType.UBYTE,
                                (short) 255,
                                info.numberLayout,
                                info.suffix,
                                image.toString(), null, null, null
                        );
                    } else if ("min".equals(name) || "ninf".equals(name)) {
                        return new DefaultNNumberElement(
                                NElementType.UBYTE,
                                (short) 0,
                                info.numberLayout,
                                info.suffix,
                                image.toString(), null, null, null
                        );
                    }
                    break;
                }
                case S16: {
                    if ("max".equals(name) || "pinf".equals(name)) {
                        return new DefaultNNumberElement(
                                NElementType.USHORT,
                                65535,
                                info.numberLayout,
                                info.suffix,
                                image.toString(), null, null, null
                        );
                    } else if ("min".equals(name) || "ninf".equals(name)) {
                        return new DefaultNNumberElement(
                                NElementType.USHORT,
                                0,
                                info.numberLayout,
                                info.suffix,
                                image.toString(), null, null, null
                        );
                    }
                    break;
                }
                case S32:
                    if ("max".equals(name) || "pinf".equals(name)) {
                        return new DefaultNNumberElement(
                                NElementType.UINT,
                                4294967295L,
                                info.numberLayout,
                                info.suffix,
                                image.toString(), null, null, null
                        );
                    } else if ("min".equals(name) || "ninf".equals(name)) {
                        return new DefaultNNumberElement(
                                NElementType.UINT,
                                0L,
                                info.numberLayout,
                                info.suffix,
                                image.toString(), null, null, null
                        );
                    }
                    break;
                case S64: {
                    if ("max".equals(name) || "pinf".equals(name)) {
                        return new DefaultNNumberElement(
                                NElementType.ULONG,
                                new BigInteger("18446744073709551615"),
                                info.numberLayout,
                                info.suffix,
                                image.toString(), null, null, null
                        );
                    } else if ("min".equals(name) || "ninf".equals(name)) {
                        return new DefaultNNumberElement(
                                NElementType.ULONG,
                                BigInteger.ZERO,
                                info.numberLayout,
                                info.suffix,
                                image.toString(), null, null, null
                        );
                    }
                    break;
                }
            }
        } else {
            switch (info.bits) {
                case AUTO: // no type defined
                {
                    switch (name) {
                        case "max": {
                            return new DefaultNNumberElement(
                                    NElementType.INT,
                                    Integer.MAX_VALUE,
                                    info.numberLayout,
                                    info.suffix,
                                    image.toString(), null, null, null
                            );
                        }
                        case "min": {
                            return new DefaultNNumberElement(
                                    NElementType.INT,
                                    Integer.MIN_VALUE,
                                    info.numberLayout,
                                    info.suffix,
                                    image.toString(), null, null, null
                            );
                        }
                        case "nan": {
                            return new DefaultNNumberElement(
                                    NElementType.DOUBLE,
                                    Double.NaN,
                                    info.numberLayout,
                                    info.suffix,
                                    image.toString(), null, null, null
                            );
                        }
                        case "pinf": {
                            return new DefaultNNumberElement(
                                    NElementType.DOUBLE,
                                    Double.POSITIVE_INFINITY,
                                    info.numberLayout,
                                    info.suffix,
                                    image.toString(), null, null, null
                            );
                        }
                        case "ninf": {
                            return new DefaultNNumberElement(
                                    NElementType.DOUBLE,
                                    Double.NEGATIVE_INFINITY,
                                    info.numberLayout,
                                    info.suffix,
                                    image.toString(), null, null, null
                            );
                        }
                    }
                    break;
                }
                case S8: {
                    if ("max".equals(name) || "pinf".equals(name)) {
                        return new DefaultNNumberElement(
                                NElementType.BYTE,
                                Byte.MAX_VALUE,
                                info.numberLayout,
                                info.suffix,
                                image.toString(), null, null, null
                        );
                    } else if ("min".equals(name) || "ninf".equals(name)) {
                        return new DefaultNNumberElement(
                                NElementType.BYTE,
                                Byte.MIN_VALUE,
                                info.numberLayout,
                                info.suffix,
                                image.toString(), null, null, null
                        );
                    }
                    break;
                }
                case S16:
                    if ("max".equals(name) || "pinf".equals(name)) {
                        return new DefaultNNumberElement(
                                NElementType.SHORT,
                                Short.MAX_VALUE,
                                info.numberLayout,
                                info.suffix,
                                image.toString(), null, null, null
                        );
                    } else if ("min".equals(name) || "ninf".equals(name)) {
                        return new DefaultNNumberElement(
                                NElementType.SHORT,
                                Short.MIN_VALUE,
                                info.numberLayout,
                                info.suffix,
                                image.toString(), null, null, null
                        );
                    }
                    break;
                case S32:
                    if ("max".equals(name) || "pinf".equals(name)) {
                        return new DefaultNNumberElement(
                                NElementType.INT,
                                Integer.MAX_VALUE,
                                info.numberLayout,
                                info.suffix,
                                image.toString(), null, null, null
                        );
                    } else if ("min".equals(name) || "ninf".equals(name)) {
                        return new DefaultNNumberElement(
                                NElementType.INT,
                                Integer.MIN_VALUE,
                                info.numberLayout,
                                info.suffix,
                                image.toString(), null, null, null
                        );
                    }
                    break;
                case S64:
                    if ("max".equals(name) || "pinf".equals(name)) {
                        return new DefaultNNumberElement(
                                NElementType.LONG,
                                Long.MAX_VALUE,
                                info.numberLayout,
                                info.suffix,
                                image.toString(), null, null, null
                        );
                    } else if ("min".equals(name) || "ninf".equals(name)) {
                        return new DefaultNNumberElement(
                                NElementType.LONG,
                                Long.MIN_VALUE,
                                info.numberLayout,
                                info.suffix,
                                image.toString(), null, null, null
                        );
                    }
                    break;
                case BIG:
                    // BigInt doesn't have max/min in the same way, but we can support min=0 for unsigned?
                    // For signed BigInt, max/min are infinite.
                    break;
            }
        }
        return null;
    }

    private enum TSONBits {
        S8, S16, S32, S64, BIG, AUTO
    }

    private static class TSONNumberInfo {
        public boolean specialConst;      // e.g. "10" or "0x1A"
        public String baseValue;      // e.g. "10" or "0x1A"
        public String imaginaryValue; // e.g. "5" (if complex)
        public TSONBits bits = TSONBits.AUTO;     // e.g. 32, 64, -1 is big decimal, -2 is unknown yet
        public boolean unsignedNumber;    // true if 'u'
        public boolean floatingNumber;    // true if 'u'
        public String suffix;           // e.g. "ohm"
        public NNumberLayout numberLayout;           // e.g. "ohm"
        public boolean specialNumber;     // true if inf/nan
    }

    private boolean isImaginaryNumberChar(int c) {
        return c == 'i' || c == 'î';
    }

    private NElementTokenImpl readNormalNumber(StringBuilder image, int line, int col, long pos) {
        TSONNumberInfo info = new TSONNumberInfo();
        NMsg errorMessage = null;
        NElementType numberElementType = NElementType.INT;
        Number numberValue = 0;
        int initialSign = 1;
        if (image.length() > 0 && image.charAt(image.length() - 1) == '-') {
            initialSign = -1;
        }
        // --- 1. BASE DETECTION ---
        boolean isDecimal = true;
        NNumberLayout layout = NNumberLayout.DECIMAL;
        if (reader.peek() == '0') {
            int next = reader.peekAt(1);
            if (next == 'x' || next == 'b' || next == 'o') {
                isDecimal = false;
                image.append((char) reader.read()); // consume '0'
                char b = (char) reader.read();
                image.append(b); // consume 'x', 'b', or 'o'
                switch (b) {
                    case 'x':
                        layout = NNumberLayout.HEXADECIMAL;
                        break;
                    case 'b':
                        layout = NNumberLayout.BINARY;
                        break;
                    case 'o':
                        layout = NNumberLayout.OCTAL;
                        break;
                }
            }
        }

        // --- 2. REAL COMPONENT ---
        int realStart = image.length();
        if (readDigits(image, isDecimal)) {
            info.floatingNumber = true;
        }
        info.baseValue = (initialSign < 0 ? "-" : "") + image.substring(realStart);

        // --- 3. COMPLEX TRANSITION ---
        int p = reader.peek();
        if (isDecimal && (p == '+' || p == '-') && isImaginaryPartNext()) {
            char sign = (char) reader.read();
            image.append(sign);
            int imagStart = image.length();
            if (readDigits(image, true)) {
                info.floatingNumber = true;
            }
            info.imaginaryValue = (sign == '-' ? "-" : "") + image.substring(imagStart);

            if (isImaginaryNumberChar(reader.peek())) {
                image.append((char) reader.read());
            }
        } else if (isDecimal && isImaginaryNumberChar(p)) {
            // Pure imaginary case: 5i
            info.imaginaryValue = info.baseValue;
            info.baseValue = "0";
            image.append((char) reader.read());
        }

        // --- 4. TYPE SUFFIX (The Lock) ---
        p = reader.peek();
        if (p == 'u' || p == 's') {
            NamedSize ns = getSize(0, true);
            if (ns != null) {
                image.append(reader.read(ns.image.length()));
                info.unsignedNumber = ns.floatingNumber;
                info.floatingNumber = ns.floatingNumber;
                info.bits = ns.bits;
            }
        } else {
//            if (info.floatingNumber) {
//                info.bits = 64; // default to double
//            } else {
//                info.bits = 32; // default to int
//            }
        }

        // --- 5. UNIT ---
        info.suffix = consumeSuffix(image);

        if (info.imaginaryValue != null) {
            switch (info.bits) {
                case BIG: {
                    numberElementType = NElementType.BIG_COMPLEX;
                    try {
                        numberValue = NBigComplex.of(new BigDecimal(info.baseValue), new BigDecimal(info.imaginaryValue)).numberValue();
                    } catch (Exception ex) {
                        errorMessage = NMsg.ofC("%s", NException.getErrorMessage(ex));
                        numberValue = (NBigComplex.ZERO).numberValue();
                    }
                    break;
                }
                case S8:
                case S16:
                case S32: {
                    numberElementType = NElementType.FLOAT_COMPLEX;
                    try {
                        numberValue = NFloatComplex.of(Float.parseFloat(info.baseValue), Float.parseFloat(info.imaginaryValue)).numberValue();
                    } catch (Exception ex) {
                        errorMessage = NMsg.ofC("%s", NException.getErrorMessage(ex));
                        numberValue = NFloatComplex.ZERO.numberValue();
                    }
                    break;
                }
                case AUTO:
                case S64: {
                    numberElementType = NElementType.DOUBLE_COMPLEX;
                    try {
                        numberValue = NDoubleComplex.of(Double.parseDouble(info.baseValue), Double.parseDouble(info.imaginaryValue)).numberValue();
                    } catch (Exception ex) {
                        errorMessage = NMsg.ofC("%s", NException.getErrorMessage(ex));
                        numberValue = NDoubleComplex.ZERO.numberValue();
                    }
                }
            }
        } else {
            if (info.unsignedNumber) {
                BigInteger bi;
                try {
                    bi = parseBigInteger(info.baseValue, layout);
                } catch (Exception ex) {
                    errorMessage = NMsg.ofC("%s", NException.getErrorMessage(ex));
                    bi = BigInteger.ZERO;
                }
                switch (info.bits) {
                    case S8:
                        numberElementType = NElementType.UBYTE;
                        numberValue = (bi.shortValue());
                        break;
                    case S16:
                        numberElementType = NElementType.USHORT;
                        numberValue = (bi.intValue());
                        break;
                    case S32:
                        numberElementType = NElementType.UINT;
                        numberValue = (bi.longValue());
                        break;
                    case S64:
                    default:
                        numberElementType = NElementType.ULONG;
                        numberValue = (bi);
                        break;
                }
            } else {
                if (info.bits == TSONBits.BIG) {
                    if (info.baseValue.contains(".") || info.baseValue.contains("e") || info.baseValue.contains("E")) {
                        numberElementType = NElementType.BIG_DECIMAL;
                        try {
                            numberValue = (new BigDecimal(info.baseValue));
                        } catch (Exception ex) {
                            errorMessage = NMsg.ofC("%s", NException.getErrorMessage(ex));
                            numberValue = (new BigDecimal(0));
                        }
                    } else {
                        numberElementType = NElementType.BIG_INT;
                        try {
                            numberValue = (new BigInteger(info.baseValue));
                        } catch (Exception ex) {
                            errorMessage = NMsg.ofC("%s", NException.getErrorMessage(ex));
                            numberValue = (BigInteger.ZERO);
                        }
                    }
                } else {
                    switch (info.bits) {
                        case S8: {
                            numberElementType = NElementType.BYTE;
                            try {
                                numberValue = (Byte.parseByte(info.baseValue));
                            } catch (Exception ex) {
                                errorMessage = NMsg.ofC("%s", NException.getErrorMessage(ex));
                                numberValue = ((byte) 0);
                            }
                            break;
                        }
                        case S16: {
                            numberElementType = NElementType.SHORT;
                            try {
                                numberValue = (Short.parseShort(info.baseValue));
                            } catch (Exception ex) {
                                errorMessage = NMsg.ofC("%s", NException.getErrorMessage(ex));
                                numberValue = ((short) 0);
                            }
                            break;
                        }
                        case S32:
                            numberElementType = NElementType.INT;
                            if (info.baseValue.contains(".") || info.baseValue.contains("e") || info.baseValue.contains("E")) {
                                try {
                                    numberValue = (Float.parseFloat(info.baseValue));
                                } catch (Exception ex) {
                                    errorMessage = NMsg.ofC("%s", NException.getErrorMessage(ex));
                                    numberValue = (0.0f);
                                }

                            } else {
                                try {
                                    numberValue = (Integer.parseInt(info.baseValue));
                                } catch (Exception ex) {
                                    errorMessage = NMsg.ofC("%s", NException.getErrorMessage(ex));
                                    numberValue = (0);
                                }
                            }
                            break;
                        case S64: {
                            numberElementType = NElementType.LONG;
                            if (info.baseValue.contains(".") || info.baseValue.contains("e") || info.baseValue.contains("E")) {
                                try {
                                    numberValue = (Double.parseDouble(info.baseValue));
                                } catch (Exception ex) {
                                    errorMessage = NMsg.ofC("%s", NException.getErrorMessage(ex));
                                    numberValue = (0.0);
                                }
                            } else {
                                try {
                                    numberValue = (Long.parseLong(info.baseValue));
                                } catch (Exception ex) {
                                    errorMessage = NMsg.ofC("%s", NException.getErrorMessage(ex));
                                    numberValue = (0L);
                                }
                            }
                            break;
                        }
                        case AUTO: // auto detect
                        default: {
                            String baseValue = info.baseValue.replace("_", "");
                            if (baseValue.contains(".") || baseValue.contains("e") || baseValue.contains("E")) {
                                numberElementType = NElementType.DOUBLE;
                                try {
                                    numberValue = (Double.parseDouble(baseValue));
                                } catch (Exception ex) {
                                    try {
                                        numberValue = new BigDecimal(baseValue);
                                        numberElementType = NElementType.BIG_DECIMAL;
                                    } catch (Exception ex2) {
                                        errorMessage = NMsg.ofC("%s", NException.getErrorMessage(ex));
                                        numberValue = (0.0);
                                    }
                                }
                            } else {
                                numberElementType = NElementType.INT;
                                try {
                                    numberValue = (Integer.parseInt(baseValue));
                                } catch (Exception ex) {
                                    try {
                                        numberValue = (Long.parseLong(baseValue));
                                        numberElementType = NElementType.LONG;
                                    } catch (Exception ex2) {
                                        try {
                                            numberValue = new BigInteger(baseValue);
                                            numberElementType = NElementType.BIG_INT;
                                        } catch (Exception ex3) {
                                            errorMessage = NMsg.ofC("%s", NException.getErrorMessage(ex));
                                            numberValue = (0);
                                        }
                                    }
                                }
                            }
                            break;
                        }
                    }
                }
            }
        }
        return new NElementTokenImpl(image.toString(), NElementTokenType.NUMBER, "", 0, line, col, pos,
                new DefaultNNumberElement(
                        numberElementType, numberValue, layout, info.suffix,
                        image.toString(),
                        null, null, null
                )
                , errorMessage
        );
    }

    private BigInteger parseBigInteger(String value, NNumberLayout layout) {
        int radix = 10;
        switch (layout) {
            case HEXADECIMAL:
                radix = 16;
                break;
            case OCTAL:
                radix = 8;
                break;
            case BINARY:
                radix = 2;
                break;
        }
        return new BigInteger(value, radix);
    }

    private boolean isImaginaryPartNext() {
        int offset = 1; // Start peeking after the +/-
        int c = reader.peekAt(offset);

        // Skip digits, underscores, and dots
        while (Character.isDigit(c) || c == '.' || c == '_') {
            offset++;
            c = reader.peekAt(offset);
        }

        // If it ends in i or î, it's a complex literal!
        return c == 'i' || c == 'î';
    }


    private boolean readDigits(StringBuilder sb, boolean acceptFloating) {
        boolean wasFloating = false;
        while (true) {
            int c = reader.peek();
            if (Character.isDigit(c) || c == '_') {
                sb.append((char) reader.read());
            } else if ((acceptFloating && c == '.')) {
                sb.append((char) reader.read());
                wasFloating = true;
            } else if (acceptFloating && (c == 'e' || c == 'E')) {
                wasFloating = true;
                // Check if this is truly scientific notation (e followed by digit or +/-)
                int next = reader.peekAt(1);
                if (Character.isDigit(next) || next == '+' || next == '-') {
                    sb.append((char) reader.read()); // consume 'e'
                    int sign = reader.peek();
                    if (sign == '+' || sign == '-') {
                        sb.append((char) reader.read()); // consume sign
                    }
                    // Continue reading the exponent digits
                } else {
                    break; // 'e' might be the start of a unit or keyword
                }
            } else if (!acceptFloating && NHex.isHexDigit((char) c)) {
                sb.append((char) reader.read());
            } else {
                break;
            }
        }
        return wasFloating;
    }

    private String consumeSuffix(StringBuilder sb) {
        StringBuilder s = new StringBuilder();
        while (true) {
            int p = reader.peek();
            if (p == '%' || p == '_' || Character.isAlphabetic(p)) {
                char c = (char) reader.read();
                sb.append(c);
                s.append(c);
            } else {
                break;
            }
        }
        if (s.length() > 2 && s.charAt(0) == '_') {
            //drop first _ in unit
            s.deleteCharAt(0);
        }
        return s.toString();
    }


     NElementTokenImpl continueReadTemporalOrNumber() {
        int line = reader.line();
        int column = reader.column();
        long pos = reader.pos();
        if (reader.canRead(10)
                && Character.isDigit(reader.peekAt(0))
                && Character.isDigit(reader.peekAt(1))
                && Character.isDigit(reader.peekAt(2))
                && Character.isDigit(reader.peekAt(3))
                && '-' == reader.peekAt(4)
                && Character.isDigit(reader.peekAt(5))
                && Character.isDigit(reader.peekAt(6))
                && '-' == reader.peekAt(7)
                && Character.isDigit(reader.peekAt(8))
                && Character.isDigit(reader.peekAt(9))
        ) {
            if (reader.canRead(16)
                    && ((reader.peekAt(10) == 'T')
                    && Character.isDigit(reader.peekAt(11))
                    && Character.isDigit(reader.peekAt(12))
                    && ':' == reader.peekAt(13)
                    && Character.isDigit(reader.peekAt(14))
                    && Character.isDigit(reader.peekAt(15))
            )) {
                if (reader.canRead(19)
                        && (reader.peekAt(16) == ':')
                        && Character.isDigit(reader.peekAt(17))
                        && Character.isDigit(reader.peekAt(18))
                ) {
                    int h = 19;
                    if (reader.canRead(h + 1) && reader.peekAt(h) == '.') {
                        h++;
                        while (reader.canRead(h + 1) && Character.isDigit(reader.peekAt(h))) {
                            h++;
                        }
                    }
                    if (reader.canRead(h + 1) && reader.peekAt(h) == 'Z') {
                        h++;
                        String str = reader.read(h);
                        try {
                            Instant i = Instant.parse(str);
                            return new NElementTokenImpl(str, NElementTokenType.INSTANT, "", 0, line, column, pos,
                                    new DefaultNPrimitiveElement(NElementType.INSTANT, i), null);
                        } catch (Exception ex) {
                            return temporalError(str, NElementTokenType.INSTANT, NElementType.INSTANT,
                                    Instant.EPOCH, line, column, pos);
                        }
                    }
                    String str = reader.read(h);
                    try {
                        LocalDateTime i = LocalDateTime.parse(str);
                        return new NElementTokenImpl(str, NElementTokenType.LOCAL_DATETIME, "", 0, line, column, pos,
                                new DefaultNPrimitiveElement(NElementType.LOCAL_DATETIME, i), null);
                    } catch (Exception ex) {
                        return temporalError(str, NElementTokenType.LOCAL_DATETIME, NElementType.LOCAL_DATETIME,
                                LocalDateTime.MIN, line, column, pos);
                    }
                } else {
                    String str = reader.read(16);
                    try {
                        LocalDateTime i = LocalDateTime.parse(str);
                        return new NElementTokenImpl(str, NElementTokenType.LOCAL_DATETIME, "", 0, line, column, pos,
                                new DefaultNPrimitiveElement(NElementType.LOCAL_DATETIME, i), null);
                    } catch (Exception ex) {
                        return temporalError(str, NElementTokenType.LOCAL_DATETIME, NElementType.LOCAL_DATETIME,
                                LocalDateTime.MIN, line, column, pos);
                    }
                }
            } else {
                String str = reader.read(10);
                try {
                    LocalDate i = LocalDate.parse(str);
                    return new NElementTokenImpl(str, NElementTokenType.LOCAL_DATE, "", 0, line, column, pos,
                            new DefaultNPrimitiveElement(NElementType.LOCAL_DATE, i), null);
                } catch (Exception ex) {
                    return temporalError(str, NElementTokenType.LOCAL_DATE, NElementType.LOCAL_DATE,
                            LocalDate.MIN, line, column, pos);
                }
            }
        } else if (reader.canRead(8)
                && Character.isDigit(reader.peekAt(0))
                && Character.isDigit(reader.peekAt(1))
                && ':' == reader.peekAt(2)
                && Character.isDigit(reader.peekAt(3))
                && Character.isDigit(reader.peekAt(4))
                && ':' == reader.peekAt(5)
                && Character.isDigit(reader.peekAt(6))
                && Character.isDigit(reader.peekAt(7))
        ) {
            int h = 8;
            if (reader.canRead(h + 1) && reader.peekAt(h) == '.') {
                h++;
                while (reader.canRead(h + 1) && Character.isDigit(reader.peekAt(h))) {
                    h++;
                }
            }
            String str = reader.read(h);
            try {
                LocalTime i = LocalTime.parse(str);
                return new NElementTokenImpl(str, NElementTokenType.LOCAL_TIME, "", 0, line, column, pos,
                        new DefaultNPrimitiveElement(NElementType.LOCAL_TIME, i), null);
            } catch (Exception ex) {
                return temporalError(str, NElementTokenType.LOCAL_TIME, NElementType.LOCAL_TIME,
                        LocalTime.MIN, line, column, pos);
            }
        }
        return continueReadNumber();
    }

    private NElementTokenImpl temporalError(String str, NElementTokenType tt, NElementType et,
                                            Object fallbackValue, int line, int column, long pos) {
        return new NElementTokenImpl(str, tt, "", 0, line, column, pos,
                new DefaultNPrimitiveElement(et, fallbackValue),
                NMsg.ofC("Invalid %s '%s'", et.id(), str));
    }
}