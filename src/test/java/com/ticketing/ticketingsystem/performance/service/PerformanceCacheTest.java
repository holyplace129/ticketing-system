package com.ticketing.ticketingsystem.performance.service;

import com.ticketing.ticketingsystem.performance.domain.Performance;
import com.ticketing.ticketingsystem.performance.dto.request.CreatePerformanceRequest;
import com.ticketing.ticketingsystem.performance.dto.request.SeatRequest;
import com.ticketing.ticketingsystem.performance.dto.request.UpdatePerformanceRequest;
import com.ticketing.ticketingsystem.performance.repository.PerformanceRepository;
import com.ticketing.ticketingsystem.seat.domain.SeatGrade;
import com.ticketing.ticketingsystem.seat.repository.SeatRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.cache.CacheManager;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.test.util.ReflectionTestUtils;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

@SpringBootTest
@Testcontainers
class PerformanceCacheTest {

    @Container
    @ServiceConnection
    static GenericContainer<?> redis = new GenericContainer<>("redis:7-alpine")
            .withExposedPorts(6379);

    @Autowired
    private PerformanceService performanceService;

    @Autowired
    private SeatRepository seatRepository;

    @SpyBean
    private PerformanceRepository performanceRepository;

    @Autowired
    private CacheManager cacheManager;

    private static final String CACHE_NAME = "performances";
    // @PageableDefault(size=20) 기본값과 동일하게 맞춤
    private static final Pageable PAGEABLE = PageRequest.of(0, 20);
    private static final String CACHE_KEY = "page:0:size:20";

    @BeforeEach
    void setUp() {
        seatRepository.deleteAll();
        performanceRepository.deleteAll();
        Objects.requireNonNull(cacheManager.getCache(CACHE_NAME)).clear();
        clearInvocations(performanceRepository);
    }

    @Test
    @DisplayName("getList 첫 번째 호출 시 DB를 조회하고 결과를 캐시에 저장한다")
    void getList_firstCall_hitsDbAndPopulatesCache() {
        performanceService.getList(PAGEABLE);

        // DB 조회 1회 발생
        verify(performanceRepository, times(1)).findAll(any(Pageable.class));
        // 캐시에 엔트리가 생성됨
        assertThat(cacheEntry()).isNotNull();
    }

    @Test
    @DisplayName("getList 두 번째 호출은 캐시에서 반환되어 DB를 조회하지 않는다")
    void getList_secondCall_servesFromCacheWithoutDbHit() {
        performanceService.getList(PAGEABLE);  // 1차: DB 조회 → 캐시 저장
        performanceService.getList(PAGEABLE);  // 2차: 캐시 히트

        // DB 조회는 단 1회만 발생해야 함
        verify(performanceRepository, times(1)).findAll(any(Pageable.class));
    }

    @Test
    @DisplayName("공연 등록(create) 후 performances 캐시가 전체 무효화된다")
    void create_evictsPerformancesCache() {
        performanceService.getList(PAGEABLE);
        assertThat(cacheEntry()).isNotNull();

        performanceService.create(buildCreateRequest());

        assertThat(cacheEntry()).isNull();
    }

    @Test
    @DisplayName("공연 수정(update) 후 performances 캐시가 전체 무효화된다")
    void update_evictsPerformancesCache() {
        Performance saved = performanceRepository.save(
                Performance.create("테스트 공연", "설명", "서울",
                        LocalDateTime.now().plusDays(30), 0));

        performanceService.getList(PAGEABLE);
        assertThat(cacheEntry()).isNotNull();

        performanceService.update(saved.getId(), buildUpdateRequest());

        assertThat(cacheEntry()).isNull();
    }

    @Test
    @DisplayName("공연 삭제(delete) 후 performances 캐시가 전체 무효화된다")
    void delete_evictsPerformancesCache() {
        Performance saved = performanceRepository.save(
                Performance.create("테스트 공연", "설명", "서울",
                        LocalDateTime.now().plusDays(30), 0));

        performanceService.getList(PAGEABLE);
        assertThat(cacheEntry()).isNotNull();

        performanceService.delete(saved.getId());

        assertThat(cacheEntry()).isNull();
    }

    @Test
    @DisplayName("캐시 무효화 후 재조회 시 DB를 다시 조회하고 캐시를 재적재한다")
    void afterEviction_nextGetListHitsDbAndRepopulatesCache() {
        Performance saved = performanceRepository.save(
                Performance.create("테스트 공연", "설명", "서울",
                        LocalDateTime.now().plusDays(30), 0));

        performanceService.getList(PAGEABLE);   // 1차 조회 (DB 히트)
        performanceService.delete(saved.getId()); // 캐시 무효화
        clearInvocations(performanceRepository);

        performanceService.getList(PAGEABLE);   // 무효화 후 재조회 (DB 히트)

        verify(performanceRepository, times(1)).findAll(any(Pageable.class));
        assertThat(cacheEntry()).isNotNull();
    }

    private org.springframework.cache.Cache.ValueWrapper cacheEntry() {
        return Objects.requireNonNull(cacheManager.getCache(CACHE_NAME)).get(CACHE_KEY);
    }

    private CreatePerformanceRequest buildCreateRequest() {
        SeatRequest seat = new SeatRequest();
        ReflectionTestUtils.setField(seat, "seatNumber", "A1");
        ReflectionTestUtils.setField(seat, "grade", SeatGrade.A);
        ReflectionTestUtils.setField(seat, "price", 50000L);

        CreatePerformanceRequest req = new CreatePerformanceRequest();
        ReflectionTestUtils.setField(req, "name", "새 공연");
        ReflectionTestUtils.setField(req, "description", "설명");
        ReflectionTestUtils.setField(req, "venue", "서울");
        ReflectionTestUtils.setField(req, "performDate", LocalDateTime.now().plusDays(30));
        ReflectionTestUtils.setField(req, "seats", List.of(seat));
        return req;
    }

    private UpdatePerformanceRequest buildUpdateRequest() {
        UpdatePerformanceRequest req = new UpdatePerformanceRequest();
        ReflectionTestUtils.setField(req, "name", "수정된 공연");
        ReflectionTestUtils.setField(req, "description", "수정 설명");
        ReflectionTestUtils.setField(req, "venue", "부산");
        ReflectionTestUtils.setField(req, "performDate", LocalDateTime.now().plusDays(60));
        return req;
    }
}
