package com.agentguard.audit;

import com.agentguard.domain.entity.AuditLog;
import com.agentguard.repository.AuditLogRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.time.temporal.ChronoUnit;

/**
 * 审计哈希链：让审计日志"可验证不可篡改"。
 *
 * <p>做法：每条日志记录 chainId（链分区）+ seq（序号）+ prevHash（上一条哈希）+ hash（本条哈希），
 * hash = SHA-256(chainId | seq | prevHash | 关键业务字段)。
 * 任何一条被改写或删除，后面所有记录的 hash 都会对不上，校验时能精确定位到第一处断裂。
 *
 * <p>前提：同一条链必须只有一个写入者，否则会分叉。
 * <ul>
 *     <li>Kafka 模式：同一个消费组内每个分区只有一个消费者，天然满足；</li>
 *     <li>db 直写模式：只在单实例下成立，多实例请务必打开 Kafka 模式。</li>
 * </ul>
 *
 * <p>注意：哈希链能防"事后改库"，但防不住有数据库写权限的人重算整条链。
 * 真正更强的做法是把链头定期锚定到外部系统（WORM 对象存储、区块链、只读审计库）。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AuditChainService {

    private static final String SEP = "\u0001";
    private static final String GENESIS = "GENESIS";

    private final AuditLogRepository auditLogRepository;

    /** 每条链的"链头"（最新序号与哈希），避免每写一条都查库 */
    private final Map<Integer, ChainHead> heads = new ConcurrentHashMap<>();
    private final Map<Integer, Object> locks = new ConcurrentHashMap<>();

    public record ChainHead(long seq, String hash) {
    }

    /**
     * 链路由：按 Agent 分链，同一个 Agent 的调用落在同一条链上，顺序与因果关系可追溯。
     *
     * <p>投递端（KafkaAuditSink）与消费端（AuditKafkaConsumer）必须用同一个公式，
     * 否则会出现"投递时按 Agent 分链、落库时全写进 1 号链"的错配。
     */
    public static int chainIdFor(Long agentId, int partitions) {
        int total = Math.max(partitions, 1);
        if (agentId == null) {
            return 1;
        }
        return (int) (Math.abs(agentId) % total) + 1;
    }

    public record ChainVerifyResult(int chainId, long total, boolean valid, Long brokenSeq, String message) {
    }

    /** 给日志实体补上链字段（seq / prevHash / hash），并推进链头 */
    public void append(AuditLog entity, int chainId) {
        Object lock = locks.computeIfAbsent(chainId, k -> new Object());
        synchronized (lock) {
            ChainHead head = heads.computeIfAbsent(chainId, this::loadHead);
            long seq = head.seq() + 1;
            String prevHash = head.seq() == 0 ? GENESIS : head.hash();
            entity.setChainId(chainId);
            entity.setSeq(seq);
            entity.setPrevHash(prevHash);
            entity.setHash(computeHash(chainId, seq, prevHash, entity));
            heads.put(chainId, new ChainHead(seq, entity.getHash()));
        }
    }

    private ChainHead loadHead(int chainId) {
        Optional<AuditLog> last = auditLogRepository.findTopByChainIdOrderBySeqDesc(chainId);
        return last.map(l -> new ChainHead(l.getSeq() == null ? 0 : l.getSeq(),
                        l.getHash() == null ? GENESIS : l.getHash()))
                .orElse(new ChainHead(0, GENESIS));
    }

    /** 链头缓存可能因人工改库而失真，提供显式重载入口 */
    public void reload() {
        heads.clear();
    }

    public static String computeHash(int chainId, long seq, String prevHash, AuditLog e) {
        String payload = String.join(SEP,
                String.valueOf(chainId),
                String.valueOf(seq),
                prevHash == null ? GENESIS : prevHash,
                nullToEmpty(e.getRequestId()),
                String.valueOf(e.getAgentId()),
                nullToEmpty(e.getResourceCode()),
                e.getDecision() == null ? "" : e.getDecision().name(),
                String.valueOf(e.getStatusCode()),
                // 时间戳统一截断到毫秒：数据库通常只保留到微秒甚至毫秒，
                // 不截断的话"写入时算的哈希"和"从库里读出来重算的哈希"会对不上
                e.getCreatedAt() == null ? "" : e.getCreatedAt().truncatedTo(ChronoUnit.MILLIS).toString(),
                nullToEmpty(e.getReqSummary()),
                nullToEmpty(e.getRespSummary()));
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(payload.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception ex) {
            throw new IllegalStateException("计算审计哈希失败", ex);
        }
    }

    /** 按 seq 顺序走一遍链，返回第一处断裂位置 */
    @Transactional(readOnly = true)
    public ChainVerifyResult verify(int chainId) {
        List<AuditLog> logs = auditLogRepository.findByChainIdOrderBySeqAsc(chainId);
        long expectedSeq = 1;
        String expectedPrev = GENESIS;
        for (AuditLog entity : logs) {
            long seq = entity.getSeq() == null ? -1 : entity.getSeq();
            if (seq != expectedSeq) {
                return new ChainVerifyResult(chainId, logs.size(), false, seq,
                        "序号不连续：期望 " + expectedSeq + "，实际 " + seq + "（可能有记录被删除）");
            }
            if (!expectedPrev.equals(entity.getPrevHash())) {
                return new ChainVerifyResult(chainId, logs.size(), false, seq,
                        "prevHash 与上一条记录的 hash 不一致（链被改写）");
            }
            String recomputed = computeHash(chainId, seq, entity.getPrevHash(), entity);
            if (!recomputed.equals(entity.getHash())) {
                return new ChainVerifyResult(chainId, logs.size(), false, seq,
                        "内容与哈希不匹配（该条记录被篡改）");
            }
            expectedPrev = entity.getHash();
            expectedSeq++;
        }
        return new ChainVerifyResult(chainId, logs.size(), true, null, "哈希链完整，未发现篡改");
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }
}
