package com.yunchi.rc.audit;

import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface OperationLogMapper {
    int insert(AuditRecord record);
}
