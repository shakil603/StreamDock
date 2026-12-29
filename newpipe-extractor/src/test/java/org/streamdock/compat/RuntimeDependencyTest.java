package org.streamdock.compat;

import org.junit.Test;
import org.schabi.newpipe.extractor.services.youtube.protos.video.Xtags;
import org.schabi.newpipe.extractor.utils.JavaScript;

import static org.junit.Assert.assertEquals;

/** Regression coverage for the direct Rhino/protobuf paths used by NewPipe. */
public class RuntimeDependencyTest {
    @Test public void directRhinoContextNeedsNoScriptEngineAdapter() {
        JavaScript.compileOrThrow("function add(a, b) { return a + b; }");
        assertEquals("42.0", JavaScript.run(
            "function answer() { return 6 * 7; }", "answer"));
    }

    @Test public void protobufLiteMessagesRoundTrip() throws Exception {
        final Xtags.KeyValuePair pair = Xtags.KeyValuePair.newBuilder()
            .setKey("key")
            .setValue("value")
            .build();
        final Xtags.XTags original = Xtags.XTags.newBuilder().addXtags(pair).build();
        final Xtags.XTags restored = Xtags.XTags.parseFrom(original.toByteArray());

        assertEquals(1, restored.getXtagsCount());
        assertEquals("key", restored.getXtags(0).getKey());
        assertEquals("value", restored.getXtags(0).getValue());
    }
}
