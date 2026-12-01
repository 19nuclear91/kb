package com.zhishiku.kb.common.domain.dto.conflict;

import com.zhishiku.kb.common.domain.dto.conflict.ConflictProtocol.Block;
import com.zhishiku.kb.common.domain.dto.conflict.ConflictProtocol.Source;
import com.zhishiku.kb.common.enums.conflict.ConflictBlockKind;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;

/**
 * 双方共享的有序材料摘要编码，不依赖 JSON 字段顺序或运行环境。
 * 字符串使用UTF-8字节和8字节长度前缀，null使用负一标记；整数使用大端64位，
 * 可空整数另带存在标记；不做Unicode规范化，摘要使用小写SHA-256十六进制编码。
 */
public final class ConflictMaterialIdentity {
    private ConflictMaterialIdentity() {
    }

    /** 摘要包含可信定位、完整表格形状以及逐字正文，不修改输入文本。 */
    public static String structureDigest(List<Block> blocks) {
        Encoder encoder = new Encoder("conflict-structure-v1");
        encoder.number(blocks.size());
        int index = 0;
        for (Block block : blocks) {
            if (block.index() != index || block.text() == null || block.kind() == null
                    || (block.kind() == ConflictBlockKind.TABLE) != (block.tableCells() != null)) {
                throw new IllegalArgumentException("结构快照不完整");
            }
            encoder.number(index++);
            encoder.text(block.kind().name());
            encoder.text(block.text());
            encoder.text(block.heading());
            encoder.optionalNumber(block.page());
            encoder.optionalNumber(block.lineStart());
            encoder.optionalNumber(block.lineEnd());
            encoder.optionalNumber(block.charStart());
            encoder.optionalNumber(block.charEnd());
            encoder.text(block.locator());
            if (block.tableCells() == null) {
                encoder.number(-1);
            } else {
                encoder.number(block.tableCells().size());
                for (List<String> row : block.tableCells()) {
                    encoder.number(row.size());
                    row.forEach(encoder::text);
                }
            }
        }
        return encoder.finish();
    }

    /** 从实际发送材料重新计算摘要，不只依赖调用者声明的结构摘要。 */
    public static String inputDigest(Source source) {
        String structure = structureDigest(source.blocks());
        if (!structure.equals(source.structureDigest())) {
            throw new IllegalArgumentException("结构摘要不匹配");
        }
        Encoder encoder = new Encoder("conflict-source-input-v1");
        encoder.text(source.role().name());
        encoder.number(source.documentId());
        encoder.number(source.versionId());
        encoder.number(source.parseTaskId());
        encoder.number(source.parseGeneration());
        encoder.text(source.parserIdentity());
        encoder.number(source.applicabilityRevision());
        encoder.text(source.applicabilityKind().name());
        encoder.text(source.effectiveFrom() == null ? null : source.effectiveFrom().toString());
        encoder.text(source.effectiveUntil() == null ? null : source.effectiveUntil().toString());
        encoder.text(structure);
        return encoder.finish();
    }

    /** 有序、带长度前缀的解析器身份，区分缺失版本与空版本。 */
    public static String parserIdentity(String name, String version) {
        Encoder encoder = new Encoder("conflict-parser-v1");
        encoder.text(name);
        encoder.text(version);
        return encoder.finish();
    }

    private static final class Encoder {
        private final MessageDigest digest;

        private Encoder(String domain) {
            try {
                digest = MessageDigest.getInstance("SHA-256");
            } catch (NoSuchAlgorithmException error) {
                throw new IllegalStateException("SHA-256 不可用");
            }
            text(domain);
        }

        private void number(long value) {
            for (int shift = 56; shift >= 0; shift -= 8) {
                digest.update((byte) (value >>> shift));
            }
        }

        private void optionalNumber(Integer value) {
            digest.update((byte) (value == null ? 0 : 1));
            if (value != null) {
                number(value);
            }
        }

        private void text(String value) {
            if (value == null) {
                number(-1);
                return;
            }
            if (value.codePoints().anyMatch(code -> code >= Character.MIN_SURROGATE
                    && code <= Character.MAX_SURROGATE)) {
                throw new IllegalArgumentException("结构快照含无效 Unicode");
            }
            byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
            number(bytes.length);
            digest.update(bytes);
        }

        private String finish() {
            return HexFormat.of().formatHex(digest.digest());
        }
    }
}
