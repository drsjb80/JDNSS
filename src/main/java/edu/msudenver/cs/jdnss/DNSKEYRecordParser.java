package edu.msudenver.cs.jdnss;

final class DNSKEYRecordParser implements RecordParser {
    @Override
    public void parse(final Parser parser, final ParsingContext context) throws Exception {
        final int flags = parser.getInt("flags");
        final int protocol = parser.getInt("protocol");
        if (protocol != 3) {
            throw new RuntimeException("DNSKEY protocol must be 3");
        }
        final int algorithm = parser.getInt("algorithm");
        final boolean inParentheses = parser.optionalLeftParen();
        final String publicKey = parser.getBase64(inParentheses);

        context.getZone().add(context.getCurrentName(),
            new DNSKEYRR(context.getCurrentName(), context.getCurrentTTL(), flags, protocol,
                algorithm, publicKey));
    }
}
