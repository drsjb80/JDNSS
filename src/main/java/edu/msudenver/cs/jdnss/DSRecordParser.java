package edu.msudenver.cs.jdnss;

/** "shop 3600 IN DS 22684 13 2 308B95B6...", the digest in hex (RFC 4034 section 5.3). */
final class DSRecordParser implements RecordParser {
    @Override
    public void parse(final Parser parser, final ParsingContext context) throws Exception {
        final int keyTag = parser.getInt("key tag");
        final int algorithm = parser.getInt("algorithm");
        final int digestType = parser.getInt("digest type");
        final boolean inParentheses = parser.optionalLeftParen();
        final String digest = parser.getHexData(inParentheses);

        context.getZone().add(context.getCurrentName(),
            new DSRR(context.getCurrentName(), context.getCurrentTTL(), keyTag, algorithm,
                digestType, digest));
    }
}
