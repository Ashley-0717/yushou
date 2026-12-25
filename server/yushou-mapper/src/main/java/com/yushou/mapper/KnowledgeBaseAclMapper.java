package com.yushou.mapper;

import org.apache.ibatis.annotations.Mapper;

import com.yushou.model.dto.AclRow;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * 知识库 ACL 明细（knowledge_base_acl）：subject_key 为部门 ID / 角色 code / 用户 ID 字符串。
 */
@Mapper
public interface KnowledgeBaseAclMapper {

    @Select("""
            SELECT subject_type AS subjectType, subject_key AS subjectKey
            FROM knowledge_base_acl
            WHERE tenant_id = #{tenantId} AND kb_id = #{kbId}
            ORDER BY subject_type, subject_key
            """)
    List<AclRow> selectByKb(@Param("tenantId") long tenantId, @Param("kbId") long kbId);

    @Select("""
            <script>
            SELECT kb_id AS kbId, subject_type AS subjectType, subject_key AS subjectKey
            FROM knowledge_base_acl
            WHERE tenant_id = #{tenantId}
              AND kb_id IN
              <foreach collection="kbIds" item="kbId" open="(" separator="," close=")">#{kbId}</foreach>
            ORDER BY kb_id, subject_type, subject_key
            </script>
            """)
    List<AclRowWithKb> selectByKbIds(@Param("tenantId") long tenantId, @Param("kbIds") List<Long> kbIds);

    @Insert("""
            INSERT INTO knowledge_base_acl (tenant_id, kb_id, subject_type, subject_key)
            VALUES (#{tenantId}, #{kbId}, #{subjectType}, #{subjectKey})
            ON CONFLICT (kb_id, subject_type, subject_key) DO NOTHING
            """)
    int insert(@Param("tenantId") long tenantId, @Param("kbId") long kbId,
               @Param("subjectType") String subjectType, @Param("subjectKey") String subjectKey);

    @Delete("DELETE FROM knowledge_base_acl WHERE tenant_id = #{tenantId} AND kb_id = #{kbId}")
    int deleteByKb(@Param("tenantId") long tenantId, @Param("kbId") long kbId);

    /** 列表组装用：带 kbId 的 ACL 行 */
    class AclRowWithKb extends AclRow {
        private Long kbId;

        public Long getKbId() { return kbId; }
        public void setKbId(Long kbId) { this.kbId = kbId; }
    }
}
