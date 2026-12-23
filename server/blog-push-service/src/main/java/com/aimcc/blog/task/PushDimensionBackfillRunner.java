package com.aimcc.blog.task;

import com.aimcc.blog.config.PushBackfillProperties;
import com.aimcc.blog.config.PushImportProperties;
import com.aimcc.blog.entity.PushCandidate;
import com.aimcc.blog.entity.PushCollection;
import com.aimcc.blog.mapper.PushCandidateMapper;
import com.aimcc.blog.mapper.PushCollectionMapper;
import com.aimcc.blog.util.ImageSize;
import com.aimcc.blog.util.ImageSizeReader;
import com.aimcc.blog.util.ThumbnailGenerator;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.ibatis.session.ExecutorType;
import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.session.SqlSessionFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

/**
 * 历史图片宽高一次性回填任务。
 *
 * <p>只在 {@code push.backfill.enabled=true} 时装配，B 机用不对外服务的 one-shot 容器运行，
 * 跑完主动退出；正常启动的 push 服务里没有这个 Bean，不受影响。
 *
 * <p>处理范围：
 * <ul>
 *   <li>候选表只处理 status=0（待收藏）。已收藏的文件已移动到 collection 目录、
 *       已过期的文件已删除，扫原路径只会得到大量缺失，它们由收藏表那遍覆盖。</li>
 *   <li>收藏表处理所有 width 为空的记录，读 collection 目录下自己的文件。</li>
 * </ul>
 *
 * <p>默认 dry-run 只统计；{@code push.backfill.apply=true} 才分批提交更新。
 * 只更新 width 为空的行，按 id 游标推进，重复执行安全（幂等）。
 */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "push.backfill", name = "enabled", havingValue = "true")
public class PushDimensionBackfillRunner implements ApplicationRunner {

    private final PushCandidateMapper pushCandidateMapper;

    private final PushCollectionMapper pushCollectionMapper;

    private final PushImportProperties pushImportProperties;

    private final PushBackfillProperties pushBackfillProperties;

    private final SqlSessionFactory sqlSessionFactory;

    @Override
    public void run(ApplicationArguments args) {
        boolean apply = pushBackfillProperties.isApply();
        int batchSize = Math.max(1, pushBackfillProperties.getBatchSize());
        Path imageDir = Path.of(pushImportProperties.getImageDir());

        log.info("========== 图片宽高回填开始：{}，图片根目录 {} ==========",
                apply ? "APPLY 正式写库" : "DRY-RUN 只统计不写库", imageDir);

        long candidateChanged = backfillCandidates(imageDir, batchSize, apply);
        long collectionChanged = backfillCollections(imageDir, batchSize, apply);
        long thumbGenerated = backfillThumbnails(imageDir, batchSize, apply);

        log.info("========== 回填完成：候选宽高{} {} 张，收藏宽高{} {} 张，缩略图{} {} 张 ==========",
                apply ? "实际更新" : "可更新(dry-run)", candidateChanged,
                apply ? "实际更新" : "可更新(dry-run)", collectionChanged,
                apply ? "已生成" : "待生成(dry-run)", thumbGenerated);

        // one-shot 进程：即使关掉 Web 容器，注册中心等组件仍可能留下非守护线程，
        // 回填结束后主动退出，让 B 机容器正常进入 Exited(0)
        System.exit(0);
    }

    /**
     * 回填待收藏候选图，返回可更新（dry-run）或已更新（apply）的条数。
     */
    private long backfillCandidates(Path imageDir, int batchSize, boolean apply) {
        long lastId = 0L;
        long scanned = 0L;
        long changed = 0L;
        long missing = 0L;
        long unreadable = 0L;

        while (true) {
            LambdaQueryWrapper<PushCandidate> query = new LambdaQueryWrapper<>();
            query.isNull(PushCandidate::getWidth)
                    .eq(PushCandidate::getStatus, PushCandidate.STATUS_PENDING)
                    .gt(PushCandidate::getId, lastId)
                    .orderByAsc(PushCandidate::getId)
                    .last("LIMIT " + batchSize);
            List<PushCandidate> batch = pushCandidateMapper.selectList(query);
            if (batch.isEmpty()) {
                break;
            }

            SqlSession batchSession = null;
            PushCandidateMapper writeMapper = pushCandidateMapper;
            if (apply) {
                // BATCH 执行器：一批 update 一次性 flush，减少 B 机到 A 机跨公网的往返次数
                batchSession = sqlSessionFactory.openSession(ExecutorType.BATCH, false);
                writeMapper = batchSession.getMapper(PushCandidateMapper.class);
            }

            try {
                for (PushCandidate candidate : batch) {
                    scanned++;
                    ReadOutcome outcome = readDimension(imageDir, candidate.getImagePath());
                    switch (outcome.status()) {
                        case FILE_MISSING -> missing++;
                        case UNREADABLE -> unreadable++;
                        case OK -> {
                            changed++;
                            if (apply) {
                                LambdaUpdateWrapper<PushCandidate> update = new LambdaUpdateWrapper<>();
                                update.eq(PushCandidate::getId, candidate.getId())
                                        .set(PushCandidate::getWidth, outcome.size().getWidth())
                                        .set(PushCandidate::getHeight, outcome.size().getHeight());
                                writeMapper.update(null, update);
                            }
                        }
                    }
                }
                if (apply) {
                    batchSession.flushStatements();
                    batchSession.commit();
                }
            } catch (RuntimeException e) {
                if (batchSession != null) {
                    batchSession.rollback();
                }
                throw e;
            } finally {
                if (batchSession != null) {
                    batchSession.close();
                }
            }

            lastId = batch.get(batch.size() - 1).getId();
            log.info("候选回填进度 lastId={}，扫描={}，{}={}，文件缺失={}，无法解析={}",
                    lastId, scanned, apply ? "已更新" : "可更新", changed, missing, unreadable);

            if (batch.size() < batchSize) {
                break;
            }
        }

        log.info("候选回填结束：扫描 {}，{} {}，文件缺失 {}，无法解析 {}",
                scanned, apply ? "实际更新" : "可更新(dry-run)", changed, missing, unreadable);
        return changed;
    }

    /**
     * 回填收藏图（含从候选移动过来的历史收藏和用户自上传）。
     */
    private long backfillCollections(Path imageDir, int batchSize, boolean apply) {
        long lastId = 0L;
        long scanned = 0L;
        long changed = 0L;
        long missing = 0L;
        long unreadable = 0L;

        while (true) {
            LambdaQueryWrapper<PushCollection> query = new LambdaQueryWrapper<>();
            query.isNull(PushCollection::getWidth)
                    .gt(PushCollection::getId, lastId)
                    .orderByAsc(PushCollection::getId)
                    .last("LIMIT " + batchSize);
            List<PushCollection> batch = pushCollectionMapper.selectList(query);
            if (batch.isEmpty()) {
                break;
            }

            SqlSession batchSession = null;
            PushCollectionMapper writeMapper = pushCollectionMapper;
            if (apply) {
                batchSession = sqlSessionFactory.openSession(ExecutorType.BATCH, false);
                writeMapper = batchSession.getMapper(PushCollectionMapper.class);
            }

            try {
                for (PushCollection collection : batch) {
                    scanned++;
                    ReadOutcome outcome = readDimension(imageDir, collection.getImagePath());
                    switch (outcome.status()) {
                        case FILE_MISSING -> missing++;
                        case UNREADABLE -> unreadable++;
                        case OK -> {
                            changed++;
                            if (apply) {
                                LambdaUpdateWrapper<PushCollection> update = new LambdaUpdateWrapper<>();
                                update.eq(PushCollection::getId, collection.getId())
                                        .set(PushCollection::getWidth, outcome.size().getWidth())
                                        .set(PushCollection::getHeight, outcome.size().getHeight());
                                writeMapper.update(null, update);
                            }
                        }
                    }
                }
                if (apply) {
                    batchSession.flushStatements();
                    batchSession.commit();
                }
            } catch (RuntimeException e) {
                if (batchSession != null) {
                    batchSession.rollback();
                }
                throw e;
            } finally {
                if (batchSession != null) {
                    batchSession.close();
                }
            }

            lastId = batch.get(batch.size() - 1).getId();
            log.info("收藏回填进度 lastId={}，扫描={}，{}={}，文件缺失={}，无法解析={}",
                    lastId, scanned, apply ? "已更新" : "可更新", changed, missing, unreadable);

            if (batch.size() < batchSize) {
                break;
            }
        }

        log.info("收藏回填结束：扫描 {}，{} {}，文件缺失 {}，无法解析 {}",
                scanned, apply ? "实际更新" : "可更新(dry-run)", changed, missing, unreadable);
        return changed;
    }

    /**
     * 为历史待看候选图和收藏图补生成缺失的缩略图（单线程逐张生成，兼容 2G 小内存）。
     */
    private long backfillThumbnails(Path imageDir, int batchSize, boolean apply) {
        long generated = 0L;

        long lastCandidateId = 0L;
        while (true) {
            LambdaQueryWrapper<PushCandidate> query = new LambdaQueryWrapper<>();
            query.eq(PushCandidate::getStatus, PushCandidate.STATUS_PENDING);
            query.gt(PushCandidate::getId, lastCandidateId);
            query.orderByAsc(PushCandidate::getId);
            query.last("LIMIT " + batchSize);
            List<PushCandidate> batch = pushCandidateMapper.selectList(query);
            if (batch.isEmpty()) {
                break;
            }
            for (PushCandidate candidate : batch) {
                if (ensureThumbnail(imageDir, candidate.getImagePath(), apply)) {
                    generated++;
                }
            }
            lastCandidateId = batch.get(batch.size() - 1).getId();
            if (batch.size() < batchSize) {
                break;
            }
        }

        long lastCollectionId = 0L;
        while (true) {
            LambdaQueryWrapper<PushCollection> query = new LambdaQueryWrapper<>();
            query.gt(PushCollection::getId, lastCollectionId);
            query.orderByAsc(PushCollection::getId);
            query.last("LIMIT " + batchSize);
            List<PushCollection> batch = pushCollectionMapper.selectList(query);
            if (batch.isEmpty()) {
                break;
            }
            for (PushCollection collection : batch) {
                if (ensureThumbnail(imageDir, collection.getImagePath(), apply)) {
                    generated++;
                }
            }
            lastCollectionId = batch.get(batch.size() - 1).getId();
            if (batch.size() < batchSize) {
                break;
            }
        }

        return generated;
    }

    private boolean ensureThumbnail(Path imageDir, String imagePath, boolean apply) {
        if (imagePath == null || imagePath.isBlank()) {
            return false;
        }
        Path source = imageDir.resolve(imagePath);
        Path thumb = imageDir.resolve(ThumbnailGenerator.thumbRelativePath(imagePath));
        if (!Files.exists(source) || Files.exists(thumb)) {
            return false;
        }
        if (!apply) {
            return true;
        }
        return ThumbnailGenerator.generateQuietly(imageDir, imagePath) != null;
    }

    /**
     * 按相对路径读一张图的显示尺寸，并区分「文件不存在」和「文件在但解析不出」。
     */
    private ReadOutcome readDimension(Path imageDir, String imagePath) {
        Path file = imageDir.resolve(imagePath);
        if (!Files.exists(file)) {
            return new ReadOutcome(ReadStatus.FILE_MISSING, null);
        }
        Optional<ImageSize> size = ImageSizeReader.read(file);
        if (size.isEmpty()) {
            return new ReadOutcome(ReadStatus.UNREADABLE, null);
        }
        return new ReadOutcome(ReadStatus.OK, size.get());
    }

    /** 单张图片的读取结果分类 */
    private enum ReadStatus {
        OK,
        FILE_MISSING,
        UNREADABLE
    }

    private record ReadOutcome(ReadStatus status, ImageSize size) {
    }
}
