package org.chaosforge.repair.jobs;

/** 定时作业：声明触发间隔与幂等周期；同一周期至多生效一次。 */
public interface Job {

    String key();

    long intervalSeconds();

    /** 返回处理结果摘要；抛异常由执行器记录并继续其他作业。 */
    String run(String period);
}
