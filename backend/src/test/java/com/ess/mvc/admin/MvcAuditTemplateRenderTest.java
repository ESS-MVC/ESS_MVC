package com.ess.mvc.admin;

import com.ess.modules.admin.dto.AuditLogDTO;
import org.junit.jupiter.api.Test;
import org.thymeleaf.context.Context;
import org.thymeleaf.spring6.SpringTemplateEngine;
import org.thymeleaf.templatemode.TemplateMode;
import org.thymeleaf.templateresolver.StringTemplateResolver;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import static org.junit.jupiter.api.Assertions.*;

/** Render the actual production audit detail cell using the Spring/Thymeleaf engine. */
class MvcAuditTemplateRenderTest {

    private String render(String before,String after) throws Exception {
        String source;
        try (var template=getClass().getResourceAsStream("/templates/mvc/admin/audit-logs.html")) {
            assertNotNull(template);
            source=new String(template.readAllBytes(),StandardCharsets.UTF_8);
        }
        int start=source.indexOf("<td th:with=\"hasBefore=");
        assertTrue(start>=0,"real detail cell not found");
        int end=source.indexOf("</td>",start);
        assertTrue(end>start);
        String cell=source.substring(start,end+5);
        var resolver=new StringTemplateResolver();
        resolver.setTemplateMode(TemplateMode.HTML);
        resolver.setCacheable(false);
        var engine=new SpringTemplateEngine();
        engine.setTemplateResolver(resolver);
        var context=new Context(Locale.forLanguageTag("vi"));
        context.setVariable("entry",AuditLogDTO.builder().beforeStateJson(before).afterStateJson(after).build());
        return engine.process(cell,context);
    }

    @Test void realJsonStringsRenderAndRemainEscaped() throws Exception {
        String html=render("{\"probe\":\"<script>\"}","{\"state\":\"updated\"}");
        assertTrue(html.contains("<details"));
        assertTrue(html.contains("&lt;script&gt;"));
        assertTrue(html.contains("updated"));
        assertFalse(html.contains("<script>"));
        assertEquals(2,html.split("<pre",-1).length-1);
    }

    @Test void oneSidedJsonDoesNotRequireOtherState() throws Exception {
        String html=render(null,"{\"status\":\"ok\"}");
        assertTrue(html.contains("<details"));
        assertTrue(html.contains("status"));
        assertEquals(1,html.split("<pre",-1).length-1);
    }

    @Test void nullAndBlankStatesUseOnlyPlaceholder() throws Exception {
        String html=render(null,"   ");
        assertFalse(html.contains("<details"));
        assertFalse(html.contains("<pre"));
        assertTrue(html.contains("<span"));
    }
}
