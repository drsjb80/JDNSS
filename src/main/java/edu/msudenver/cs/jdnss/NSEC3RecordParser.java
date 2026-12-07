package edu.msudenver.cs.jdnss;

import java.util.EnumSet;
import java.util.Set;

/**
 * hash-algorithm flags iterations salt next-hashed-owner-name types...
 * (RFC 5155 section 3.3), with parentheses anywhere after the salt, as
 * dnssec-signzone writes them, or none.
 */
final class NSEC3RecordParser implements RecordParser {
    @Override
    public void parse(final Parser parser, final ParsingContext context) throws Exception {
        final int hashAlgorithm = parser.getInt("hash algorithm");
        final int flags = parser.getInt("flags");
        final int iterations = parser.getInt("iterations");
        final String salt = parser.getSalt();
        final boolean inParentheses = parser.optionalLeftParen();
        final String nextHashedOwnerName = parser.getBase32Hex();

        // The types end at ")", or where the next record starts; that word
        // is put back for it.  An empty non-terminal has no types at all.
        final Set<RRCode> types = EnumSet.noneOf(RRCode.class);
        RRCode token = parser.getNextToken();
        while (parser.isARR(token)) {
            types.add(token);
            token = parser.getNextToken();
        }
        if (inParentheses) {
            parser.ensureToken(token, RRCode.RPAREN, "right paren");
        } else {
            parser.pushBack();
        }

        context.getZone().add(context.getCurrentName(), new NSEC3RR(context.getCurrentName(),
                context.getCurrentTTL(), hashAlgorithm, flags, iterations, salt,
                nextHashedOwnerName, types));
    }
}
