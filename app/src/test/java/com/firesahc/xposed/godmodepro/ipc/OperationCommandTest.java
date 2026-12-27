package com.firesahc.xposed.godmodepro.ipc;

import com.firesahc.xposed.godmodepro.rule.Rule;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import org.junit.Test;
import static org.junit.Assert.*;

public class OperationCommandTest {
    @Test public void preservesRemovalModesAndSparsePatches() {
        roundTrip(new Rule.Remove(true));
        roundTrip(new Rule.Remove(false));
        roundTrip(new Rule.Modify(null, null, 0f, null, "", null));
        roundTrip(new Rule.Modify(0, 8192, 1f, 13.25f, "中文:🥝\n标题", null));
    }

    @Test public void rejectsLegacyOffsetsEvenAlongsideValidChanges() {
        for (String key : new String[]{"xOffset", "yOffset"}) {
            String command = encode("{\"width\":42,\"" + key + "\":0}");
            assertThrows(IllegalArgumentException.class, () -> OperationCommand.decode(command));
        }
    }

    @Test public void invalidInputCannotAccidentallyBecomeRemoval() {
        for (String command : new String[] {null, "op:", "op:modify:***", "op:gone:1",
                encode("{}"), encode("{\"text\":null}"), encode("{\"width\":1.5}"),
                encode("{\"height\":-1}"), encode("{\"alpha\":\"0\"}"),
                encode("{\"height\":1,\"typo\":9}"), encode("{\"image\":\"abc\"}")}) {
            assertThrows(IllegalArgumentException.class, () -> OperationCommand.decode(command));
        }
    }

    private static String encode(String body) {
        return "op:modify:" + Base64.getEncoder().encodeToString(body.getBytes(StandardCharsets.UTF_8));
    }

    private static void roundTrip(Rule.ElementOperation op) {
        assertEquals(op, OperationCommand.decode(OperationCommand.encode(op)));
    }
}
