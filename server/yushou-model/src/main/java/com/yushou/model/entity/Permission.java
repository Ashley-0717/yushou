package com.yushou.model.entity;

import lombok.Data;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

/**
 * 表 permission 对应的实体（按新 V1 基线生成）。
 */
@Data
@TableName("permission")
public class Permission {

    @TableId(type = IdType.ASSIGN_ID)
    private String code;

    private String module;

    private String moduleName;

    private String name;

    private String description;

    private Integer sortNo;

}