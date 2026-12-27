package com.ess.modules.constraint.repository;

import com.ess.modules.constraint.entity.ExamSlotConfig;
import com.ess.modules.constraint.entity.ExamTimeframeConfig;
import com.ess.modules.constraint.service.TimeframePolicy;
import org.junit.jupiter.api.Test;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Transactional;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ExamTimeframeConfigRepositoryContractTest {
    @Test void splitCollectionFetchPreservesFourSlotsAndTwoHolidays() throws Exception {
        var repository = mock(ExamTimeframeConfigRepository.class, CALLS_REAL_METHODS);
        var from = LocalDate.of(2028, 1, 3);
        var slots = java.util.stream.IntStream.rangeClosed(1, 4).mapToObj(i ->
            ExamSlotConfig.builder().slotNumber(i).label("Ca " + i)
                .startTime(List.of(LocalTime.of(7,30), LocalTime.of(9,30), LocalTime.of(13,30), LocalTime.of(15,30)).get(i-1))
                .durationMinutes(90).bufferMinutes(20).enabled(true).build()).toList();
        var config = ExamTimeframeConfig.builder().startDate(from).endDate(from.plusDays(7))
            .slots(slots).excludedDates(Set.of(from.plusDays(5), from.plusDays(6))).build();
        doReturn(Optional.of(config)).when(repository).findLatestWithSlots();
        var result = repository.findTopByOrderByIdDesc().orElseThrow();
        assertEquals(4, result.getSlots().size());
        assertEquals(2, result.getExcludedDates().size());
        int windows = 0;
        var policy = new TimeframePolicy();
        for (var day=from; !day.isAfter(config.getEndDate()); day=day.plusDays(1))
            for (int slot=1;slot<=4;slot++) if (policy.validateSlot(day,slot,result).isEmpty()) windows++;
        assertEquals(24,windows);
        assertFalse(policy.validateSlot(from.plusDays(5),1,result).isEmpty());
        slots.getFirst().setBufferMinutes(40);
        assertFalse(policy.validateSlot(from,1,result).isEmpty());
        var query=ExamTimeframeConfigRepository.class.getMethod("findLatestWithSlots").getAnnotation(Query.class).value();
        assertTrue(query.contains("join fetch t.slots"));
        assertFalse(query.contains("excludedDates"));
        assertTrue(ExamTimeframeConfigRepository.class.getMethod("findTopByOrderByIdDesc")
            .getAnnotation(Transactional.class).readOnly());
    }
    @Test void emptyConfigurationStillReturnsEmpty() {
        var repository=mock(ExamTimeframeConfigRepository.class,CALLS_REAL_METHODS);
        doReturn(Optional.empty()).when(repository).findLatestWithSlots();
        assertTrue(repository.findTopByOrderByIdDesc().isEmpty());
    }
}
