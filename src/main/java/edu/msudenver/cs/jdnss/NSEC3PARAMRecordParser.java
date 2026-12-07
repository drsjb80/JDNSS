package edu.msudenver.cs.jdnss;

/** hash-algorithm flags iterations salt (RFC 5155 section 4.3). */
final class NSEC3PARAMRecordParser implements RecordParser {
    @Override
    public void parse(final Parser parser, final ParsingContext context) throws Exception {
        final int hashAlgorithm = parser.getInt("hash algorithm");
        final int flags = parser.getInt("flags");
        final int iterations = parser.getInt("iterations");
        final String salt = parser.getSalt();

        context.getZone().add(context.getCurrentName(), new NSEC3PARAMRR(context.getCurrentName(),
                context.getCurrentTTL(), hashAlgorithm, flags, iterations, salt));
    }
}
