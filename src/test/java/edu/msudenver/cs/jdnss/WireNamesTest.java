package edu.msudenver.cs.jdnss;

import org.junit.Assert;
import org.junit.Test;

public class WireNamesTest {

    @Test
    public void readsUncompressedNameAndReportsNextOffset() throws Exception {
        byte[] message = new WireBytes().u8(0xff).name("www.example.com").u8(0xee).toByteArray();

        WireNames.NameRead read = WireNames.readName(message, 1);

        Assert.assertArrayEquals(WireBytes.name("www.example.com", true), read.wire());
        Assert.assertEquals(message.length - 1, read.next());
    }

    @Test
    public void readsRootName() throws Exception {
        WireNames.NameRead read = WireNames.readName(new byte[] {0}, 0);

        Assert.assertArrayEquals(new byte[] {0}, read.wire());
        Assert.assertEquals(1, read.next());
        Assert.assertEquals(".", WireNames.toText(read.wire()));
    }

    @Test
    public void followsBackwardPointerAndResumesAfterIt() throws Exception {
        WireBytes w = new WireBytes().name("example.com");
        int second = w.size();
        w.labels("www").pointer(0).u8(0xee);
        byte[] message = w.toByteArray();

        WireNames.NameRead read = WireNames.readName(message, second);

        Assert.assertEquals("www.example.com", WireNames.toText(read.wire()));
        Assert.assertEquals(message.length - 1, read.next());
    }

    @Test
    public void followsChainOfBackwardPointers() throws Exception {
        WireBytes w = new WireBytes().name("com");
        int example = w.size();
        w.labels("example").pointer(0);
        int www = w.size();
        w.labels("www").pointer(example);
        byte[] message = w.toByteArray();

        Assert.assertEquals("www.example.com",
                WireNames.toText(WireNames.readName(message, www).wire()));
    }

    @Test(expected = MalformedMessageException.class)
    public void rejectsForwardPointer() throws Exception {
        byte[] message = new WireBytes().pointer(2).name("com").toByteArray();
        WireNames.readName(message, 0);
    }

    @Test(expected = MalformedMessageException.class)
    public void rejectsPointerToItself() throws Exception {
        byte[] message = new WireBytes().pointer(0).toByteArray();
        WireNames.readName(message, 0);
    }

    @Test
    public void rejectsLoopThroughEarlierLabel() {
        // offset 0: label "a", then a pointer back to offset 0 -> a.a.a.a...
        // The 255-byte limit would also stop this eventually; check that the
        // pointer rule catches it on the first jump.
        byte[] message = new WireBytes().labels("a").pointer(0).toByteArray();
        MalformedMessageException e = Assert.assertThrows(MalformedMessageException.class,
                () -> WireNames.readName(message, 0));
        Assert.assertEquals("compression pointer does not point backward", e.getMessage());
    }

    @Test(expected = MalformedMessageException.class)
    public void rejectsNameLongerThan255Bytes() throws Exception {
        WireBytes w = new WireBytes();
        for (int i = 0; i < 5; i++) {
            w.labels("a".repeat(63));
        }
        w.u8(0);
        WireNames.readName(w.toByteArray(), 0);
    }

    @Test(expected = MalformedMessageException.class)
    public void rejectsLabelRunningPastEnd() throws Exception {
        byte[] message = new WireBytes().u8(10).bytes("abc".getBytes()).toByteArray();
        WireNames.readName(message, 0);
    }

    @Test(expected = MalformedMessageException.class)
    public void rejectsMissingTerminator() throws Exception {
        WireNames.readName(new WireBytes().labels("com").toByteArray(), 0);
    }

    @Test(expected = MalformedMessageException.class)
    public void rejectsReservedLabelType() throws Exception {
        WireNames.readName(new byte[] {0x40, 0}, 0);
    }

    @Test(expected = MalformedMessageException.class)
    public void rejectsTruncatedPointer() throws Exception {
        WireNames.readName(new byte[] {(byte) 0xc0}, 0);
    }

    @Test(expected = MalformedMessageException.class)
    public void rejectsStartOutsideMessage() throws Exception {
        WireNames.readName(new byte[] {0}, 1);
    }

    @Test
    public void comparesNamesIgnoringAsciiCase() {
        Assert.assertTrue(WireNames.equalsIgnoreCase(
                WireBytes.name("WWW.Example.COM", true), WireBytes.name("www.example.com", true)));
        Assert.assertFalse(WireNames.equalsIgnoreCase(
                WireBytes.name("www.example.com", true), WireBytes.name("www.example.org", true)));
        Assert.assertFalse(WireNames.equalsIgnoreCase(
                WireBytes.name("a.b", true), WireBytes.name("ab", true)));
    }

    @Test
    public void caseFoldingOnlyAppliesToLetters() {
        // '[' (0x5b) and '{' (0x7b) differ by 0x20 like 'A' and 'a' but are not letters
        byte[] left = {1, '[', 0};
        byte[] right = {1, '{', 0};
        Assert.assertFalse(WireNames.equalsIgnoreCase(left, right));
    }

    @Test
    public void toTextEscapesDotsBackslashesAndUnprintables() {
        byte[] wire = {3, 'a', '.', 'b', 2, '\\', 7, 0};
        Assert.assertEquals("a\\.b.\\\\\\007", WireNames.toText(wire));
    }
}
