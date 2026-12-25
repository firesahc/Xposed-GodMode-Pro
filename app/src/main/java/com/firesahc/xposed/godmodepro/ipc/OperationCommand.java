package com.firesahc.xposed.godmodepro.ipc;

import com.firesahc.xposed.godmodepro.rule.Rule.*;
import org.json.JSONException;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Set;

/** Editor operation wire format. Only validated typed operations cross the draft boundary. */
public final class OperationCommand {
    private static final String PREFIX = "op:modify:";
    private static final Set<String> KEYS = Set.of("width", "height", "alpha", "textSize",
            "xOffset", "yOffset", "text", "image");

    private OperationCommand() {}

    public static String encode(ElementOperation operation) {
        if (operation instanceof Remove r) return r.invisible() ? "op:invisible" : "op:gone";
        Modify m = (Modify) operation;
        try {
            JSONObject o = new JSONObject().put("width", m.width()).put("height", m.height())
                    .put("alpha", m.alpha()).put("textSize", m.textSize())
                    .put("xOffset", m.xOffset()).put("yOffset", m.yOffset())
                    .put("text", m.text()).put("image", m.image());
            return PREFIX + Base64.getEncoder().encodeToString(o.toString().getBytes(StandardCharsets.UTF_8));
        } catch (JSONException invalid) {
            throw new IllegalArgumentException(invalid);
        }
    }

    public static ElementOperation decode(String action) {
        if ("op:gone".equals(action)) return new Remove(false);
        if ("op:invisible".equals(action)) return new Remove(true);
        if (action == null || !action.startsWith(PREFIX) || action.length() > 16384)
            throw new IllegalArgumentException("Invalid operation");
        try {
            byte[] bytes = Base64.getDecoder().decode(action.substring(PREFIX.length()));
            JSONObject o = new JSONObject(new String(bytes, StandardCharsets.UTF_8));
            for (var keys = o.keys(); keys.hasNext(); ) {
                String key = keys.next();
                if (!KEYS.contains(key) || o.isNull(key)) throw new IllegalArgumentException("Invalid field");
            }
            return new Modify((Integer) o.opt("width"), (Integer) o.opt("height"),
                    decimal(o, "alpha"), decimal(o, "textSize"), (Integer) o.opt("xOffset"),
                    (Integer) o.opt("yOffset"), (String) o.opt("text"), (String) o.opt("image"));
        } catch (JSONException | ClassCastException invalid) {
            throw new IllegalArgumentException("Invalid modification", invalid);
        }
    }

    private static Float decimal(JSONObject o, String key) {
        return o.has(key) ? ((Number) o.opt(key)).floatValue() : null;
    }
}
