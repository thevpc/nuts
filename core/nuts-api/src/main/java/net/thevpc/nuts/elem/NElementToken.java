package net.thevpc.nuts.elem;

/**
 * NElementToken interface.
 *
 * @author thevpc
 * @since 0.8.0
 */
public interface NElementToken {
    /**
     * token image
     * @return token image
     */
    String image();

    /**
     * type name
     * @return type name
     */
    String typeName();

    /**
     * zero-based character offset of the first character of this token in its
     * source, or {@code -1} when the source position is unknown.
     *
     * @return start character offset
     * @since 1.2.0
     */
    default int startOffset() {
        return -1;
    }

    /**
     * zero-based character offset immediately after the last character of this
     * token in its source, or {@code -1} when the source position is unknown.
     *
     * @return exclusive end character offset
     * @since 1.2.0
     */
    default int endOffset() {
        return -1;
    }
}
