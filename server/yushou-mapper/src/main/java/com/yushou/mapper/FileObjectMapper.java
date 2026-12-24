package com.yushou.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.yushou.model.entity.FileObject;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.springframework.stereotype.Component;

@Mapper
@Component("storageFileObjectMapper")
public interface FileObjectMapper extends BaseMapper<FileObject> {

    /** 按租户查询未删除的文件元数据（第八章文档解析/预览/对话附件使用）。 */
    @Select("""
            SELECT * FROM file_object
            WHERE id = #{id} AND tenant_id = #{tenantId} AND deleted_at IS NULL
            """)
    FileObject selectActive(@Param("id") long id, @Param("tenantId") long tenantId);
}
