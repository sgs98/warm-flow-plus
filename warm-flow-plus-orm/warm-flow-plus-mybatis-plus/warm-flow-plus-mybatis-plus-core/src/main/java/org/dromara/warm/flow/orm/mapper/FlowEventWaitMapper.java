package org.dromara.warm.flow.orm.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.toolkit.Constants;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.dromara.warm.flow.orm.entity.FlowEventWait;

import java.util.List;

/**
 * 事件等待记录 Mapper。
 *
 * @author may
 */
public interface FlowEventWaitMapper extends WarmMapper<FlowEventWait> {

    /**
     * 后台跨租户扫描事件等待记录：显式忽略 MyBatis-Plus 租户拦截器，
     * 由 EventWaitProcessor 在单条处理时再绑定记录所属租户上下文。
     *
     * @param queryWrapper 扫描条件 Wrapper
     * @return 等待记录列表
     */
    @InterceptorIgnore(tenantLine = "true")
    @Select("SELECT * FROM flow_event_wait ${ew.customSqlSegment}")
    List<FlowEventWait> selectListIgnoreTenant(@Param(Constants.WRAPPER) Wrapper<FlowEventWait> queryWrapper);
}
