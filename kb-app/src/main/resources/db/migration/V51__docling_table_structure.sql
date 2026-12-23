-- 用途：保存 Docling 解析结果中的结构化表格信息，兼容现有二维 table_cells 数据。
-- 本迁移只增加可空派生字段，由 kb-app 单点执行；Worker 不运行 Flyway。

ALTER TABLE kb_document_version_block
    ADD COLUMN table_structure JSONB,
    ADD CONSTRAINT ck_document_version_block_table_structure_object
        CHECK (table_structure IS NULL OR jsonb_typeof(table_structure) = 'object');

COMMENT ON COLUMN kb_document_version_block.table_structure IS
    'Docling 结构化表格信息，包含单元格位置、合并范围和来源坐标；为空表示无扩展表格数据';
