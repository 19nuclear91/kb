package com.zhishiku.kb.app.service.impl.conflict;

import com.zhishiku.kb.app.service.impl.conflict.ConflictAccess.SourceRequest;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;

/** 创建命令的版本化摘要；参考顺序作为用户明确选择的一部分参与绑定。 */
final class ConflictCommandDigest {
    private ConflictCommandDigest() {
    }

    static String request(UUID requestId) {
        return digest(requestId.toString().getBytes(StandardCharsets.UTF_8));
    }

    static String text(String value) {
        return digest(value.getBytes(StandardCharsets.UTF_8));
    }

    static String create(long actorId, SourceRequest main, List<SourceRequest> references) {
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            try (DataOutputStream output = new DataOutputStream(bytes)) {
                output.writeUTF("kb-document-conflict-create-v1");
                output.writeLong(actorId);
                write(output, main);
                output.writeInt(references.size());
                for (SourceRequest reference : references) {
                    write(output, reference);
                }
            }
            return digest(bytes.toByteArray());
        } catch (IOException impossible) {
            throw new IllegalStateException("创建请求摘要生成失败");
        }
    }

    private static void write(DataOutputStream output, SourceRequest source) throws IOException {
        output.writeLong(source.documentId());
        output.writeLong(source.versionId());
        output.writeLong(source.applicabilityRevision());
    }

    private static String digest(byte[] input) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(input));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 不可用");
        }
    }
}
