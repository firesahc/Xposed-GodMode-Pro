package com.firesahc.xposed.godmodepro.rule;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.Base64;
import java.util.UUID;

/** Immutable wire and storage value. No process, window instance or live View is persisted. */
public record RuleDefinition(String id, String packageName, WindowSelector window, Element element) {
    public static final int MAX_LENGTH = 8192;
    private static final int SCHEMA = 1;

    /** Unknown, unidentified and activity windows must never be dismissed. */
    public record WindowSelector(String kind, String host, String owner, String title, String detail) {
        public WindowSelector {
            require("DIALOG".equals(kind) || "POPUP".equals(kind) || "ACTIVITY".equals(kind));
            require(nonempty(host) && nonempty(owner) && title != null && detail != null);
            require(host.length() <= 512 && owner.length() <= 512 && title.length() <= 256
                    && detail.length() <= 256);
            if ("ACTIVITY".equals(kind)) require(title.isEmpty() && detail.isEmpty());
            else require(nonempty(title));
        }

        public boolean isActivity() { return "ACTIVITY".equals(kind); }
    }

    /** A resource name or a static label must identify exactly one element of this class. */
    public record Element(String type, String resource, String text) {
        public Element {
            require(nonempty(type) && resource != null && text != null);
            require(type.length() <= 512 && resource.length() <= 512 && text.length() <= 256);
            require(nonempty(resource) || nonempty(text));
        }
    }

    public RuleDefinition {
        require(id != null && id.length() == 36 && UUID.fromString(id).toString().equals(id));
        require(nonempty(packageName) && packageName.length() <= 255 && window != null);
        require(window.host().startsWith(packageName + "/"));
        require(element != null || !window.isActivity());
    }

    public boolean closesWindow() { return element == null; }

    public String label() {
        if (closesWindow()) return "关闭 · " + window.title();
        return "屏蔽 · " + (element.text().isEmpty() ? element.resource() : element.text());
    }

    public String encode() {
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            DataOutputStream output = new DataOutputStream(bytes);
            output.writeByte(SCHEMA);
            output.writeUTF(id);
            output.writeUTF(packageName);
            output.writeUTF(window.kind());
            output.writeUTF(window.host());
            output.writeUTF(window.owner());
            output.writeUTF(window.title());
            output.writeUTF(window.detail());
            output.writeBoolean(element != null);
            if (element != null) {
                output.writeUTF(element.type());
                output.writeUTF(element.resource());
                output.writeUTF(element.text());
            }
            String encoded = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes.toByteArray());
            require(encoded.length() <= MAX_LENGTH);
            return encoded;
        } catch (IOException impossible) {
            throw new IllegalArgumentException(impossible);
        }
    }

    public static RuleDefinition decode(String encoded) {
        require(encoded != null && encoded.length() <= MAX_LENGTH);
        try {
            DataInputStream in = new DataInputStream(
                    new ByteArrayInputStream(Base64.getUrlDecoder().decode(encoded)));
            require(in.readUnsignedByte() == SCHEMA);
            String id = in.readUTF();
            String pkg = in.readUTF();
            WindowSelector window = new WindowSelector(in.readUTF(), in.readUTF(), in.readUTF(),
                    in.readUTF(), in.readUTF());
            int effect = in.readUnsignedByte();
            require(effect <= 1);
            Element element = effect == 1 ? new Element(in.readUTF(), in.readUTF(), in.readUTF()) : null;
            require(in.available() == 0);
            RuleDefinition result = new RuleDefinition(id, pkg, window, element);
            require(result.encode().equals(encoded));
            return result;
        } catch (IOException invalid) {
            throw new IllegalArgumentException("Malformed rule", invalid);
        }
    }

    private static boolean nonempty(String value) { return value != null && !value.trim().isEmpty(); }
    private static void require(boolean valid) {
        if (!valid) throw new IllegalArgumentException("Invalid rule");
    }
}
