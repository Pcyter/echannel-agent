package com.nxch.agent.rdmp.service;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;

/**
 * 需求编号取号器（ADR-20261213-04，技术设计 §5.2）：
 * t_req_code_seq 单行原子取号，LAST_INSERT_ID 连接级隔离，跳号可接受（BR-11）。
 */
@Component
public class CodeSeqGenerator {

    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final DateTimeFormatter DATE_FMT = DateTimeFormatter.ofPattern("yyyyMMdd");

    private final JdbcTemplate jdbc;

    public CodeSeqGenerator(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** 取当日下一个序号（Asia/Shanghai）。 */
    public int nextSeq(LocalDate date) {
        int updated = jdbc.update(
                "UPDATE t_req_code_seq SET seq = LAST_INSERT_ID(seq + 1) WHERE stat_date = ?", date);
        if (updated == 0) {
            // 当日行不存在：补行（seq 从 0 起）后重试一次
            jdbc.update("INSERT IGNORE INTO t_req_code_seq (stat_date, seq) VALUES (?, 0)", date);
            updated = jdbc.update(
                    "UPDATE t_req_code_seq SET seq = LAST_INSERT_ID(seq + 1) WHERE stat_date = ?", date);
            if (updated == 0) {
                throw new IllegalStateException("编号序列取号失败: " + date);
            }
        }
        Integer seq = jdbc.queryForObject("SELECT LAST_INSERT_ID()", Integer.class);
        if (seq == null) {
            throw new IllegalStateException("LAST_INSERT_ID 读取失败");
        }
        return seq;
    }

    public int nextSeqToday() {
        return nextSeq(LocalDate.now(ZONE));
    }

    /** REQ-YYYYMMDD-XXXX（Asia/Shanghai 口径）。 */
    public String nextReqCode() {
        LocalDate today = LocalDate.now(ZONE);
        int seq = nextSeq(today);
        return "REQ-" + today.format(DATE_FMT) + "-" + String.format("%04d", seq);
    }
}
