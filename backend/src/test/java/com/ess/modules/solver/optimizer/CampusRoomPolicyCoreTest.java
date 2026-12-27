package com.ess.modules.solver.optimizer;

import com.ess.modules.constraint.service.ExamRoomPolicy;
import com.ess.modules.room.entity.Room;
import com.ess.modules.student.entity.Subject;
import org.junit.jupiter.api.Test;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class CampusRoomPolicyCoreTest {
    private static Subject subject(String format,String hint) {
        return Subject.builder().subjectCode("QA").subjectName("QA").examFormat(format).specialRoomRequirement(hint).build();
    }
    private static Room room(String type) {
        return Room.builder().roomCode("QA-"+type).roomType(type).capacity(30).isActive(true).build();
    }
    private static boolean valid(String format,String hint,String type) {
        return ExamRoomPolicy.roomMatches(ExamRoomPolicy.roomNeed(subject(format,hint)),room(type));
    }
    @Test void allRecognisedPracticalOrOralAliasesNeedLabEvenWithoutHint() {
        for(String format:List.of("COMPUTER_PRACTICE","ORAL","PRACTICAL","LAB"," oral ","V\u1ea5n \u0111\u00e1p","Th\u1ef1c h\u00e0nh")) {
            for(String hint:List.of("NONE","LAB")) {
                assertTrue(valid(format,hint,"LAB"),format+" "+hint);
                for(String wrong:List.of("STANDARD","COMPUTER_ROOM","DRAWING","AUDITORIUM")) assertFalse(valid(format,hint,wrong));
            }
            for(String wrongHint:List.of("COMPUTER_ROOM","DRAWING","SPECIAL_ROOM","AUDITORIUM")) {
                for(String type:List.of("STANDARD","LAB","COMPUTER_ROOM","DRAWING","AUDITORIUM")) assertFalse(valid(format,wrongHint,type));
            }
        }
    }
    @Test void writtenFallbackOnlyAmongCampusRoomsAndExplicitHintIsExact() {
        for(String format:List.of("MULTIPLE_CHOICE","ESSAY")) {
            for(String type:List.of("STANDARD","LAB","COMPUTER_ROOM")) assertTrue(valid(format,"NONE",type));
            for(String type:List.of("DRAWING","AUDITORIUM","UNKNOWN")) assertFalse(valid(format,"NONE",type));
            assertTrue(valid(format,"COMPUTER_ROOM","COMPUTER_ROOM"));
            assertFalse(valid(format,"COMPUTER_ROOM","LAB"));
            assertTrue(valid(format,"LAB","LAB"));
            assertFalse(valid(format,"LAB","COMPUTER_ROOM"));
            assertFalse(valid(format,"DRAWING","DRAWING"));
            assertFalse(valid(format,"SPECIAL_ROOM","LAB"));
        }
        assertEquals(0, ExamRoomPolicy.roomPreference(subject("MULTIPLE_CHOICE","NONE"),room("COMPUTER_ROOM")));
        assertEquals(0, ExamRoomPolicy.roomPreference(subject("ESSAY","NONE"),room("STANDARD")));
    }
}
