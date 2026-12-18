package io.dataease.ai.engine.conversation;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import io.dataease.ai.configuration.AiConfigurationManage;
import io.dataease.ai.dao.entity.*;
import io.dataease.ai.dao.repository.*;
import io.dataease.ai.engine.runtime.*;
import io.dataease.ai.scene.report.AiReportCreateScene;
import io.dataease.ai.security.credential.AiSecrets;
import io.dataease.ai.security.identity.*;
import io.dataease.ai.server.AiConversationServer;
import io.dataease.api.ai.runtime.AiFeature;
import io.dataease.api.permissions.auth.api.InteractiveAuthApi;
import io.dataease.chart.manage.ChartViewManege;
import io.dataease.constant.AuthEnum;
import io.dataease.dao.auto.entity.CoreDatasetGroup;
import io.dataease.dataset.dao.auto.mapper.CoreDatasetGroupRepository;
import io.dataease.dataset.manage.*;
import io.dataease.enterprise.domain.*;
import io.dataease.enterprise.repository.*;
import io.dataease.enterprise.security.*;
import io.dataease.enterprise.service.ResourceAuthorizationService;
import io.dataease.extensions.datasource.dto.DatasetTableFieldDTO;
import io.dataease.permission.model.V3BaseUser;
import io.dataease.permission.util.V3UserUtil;
import io.dataease.testutil.MessageSourceTestSupport;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.context.support.StaticApplicationContext;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

class AiReportConversationIntegrationTest extends MessageSourceTestSupport {
    private static final ObjectMapper JSON=new ObjectMapper();
    private static final String PLAN="""
        {"name":"Sales","charts":[{"type":"indicator","title":"Sales","dimensions":[],"metrics":[{"fieldId":"101","aggregation":"sum"}]}]}
        """;
    private static void actor(long user,String session){
        EnterpriseIdentityContext.set(new EnterpriseIdentityContext.Identity(user,10L,false,false,session,true));
        V3UserUtil.clear();V3UserUtil.setUid(user);
        V3UserUtil.setUser(new V3BaseUser(user,10L,"fixture","Fixture",true));
        V3UserUtil.setSystemAdmin(false);
    }
    private static void session(UserSessionRepository sessions,long id,String sid,String family){
        var row=new UserSessionEntity();row.setId(sid);row.setSessionFamily(family);
        when(sessions.findById(sid)).thenReturn(Optional.of(row));
        when(sessions.countActiveFamily(eq(id),eq(10L),eq(family),anyLong())).thenReturn(1L);
    }
    private static JsonNode postJson(MockMvc mvc,String path,Object body) throws Exception{
        var response=mvc.perform(post(path).contentType("application/json").content(JSON.writeValueAsBytes(body)))
                .andReturn().getResponse();
        assertEquals(200,response.getStatus(),()->"Unexpected HTTP status "+response.getStatus());
        var node=JSON.readTree(response.getContentAsByteArray());
        return node.has("data")?node.get("data"):node;
    }
    private static JsonNode poll(MockMvc mvc,String path) throws Exception{
        long until=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(20);
        while(System.nanoTime()<until){
            var response=mvc.perform(get(path)).andReturn().getResponse();
            assertEquals(200,response.getStatus());
            var result=JSON.readTree(response.getContentAsByteArray());
            if(result.has("data"))result=result.get("data");
            if(!"RUNNING".equals(result.path("status").asText()))return result;
            Thread.sleep(25);
        }
        throw new AssertionError("Synthetic provider did not finish");
    }
    private static String frame(Map<String,Object> delta,String finish) throws Exception{
        return "data: "+JSON.writeValueAsString(Map.of("choices",List.of(Map.of("index",0,"delta",delta,"finish_reason",finish))))+"\n\n";
    }
    @Test void actualConversationHttpAndLoopbackToolTransportRespectRbacIdempotencyAndRevocation() throws Exception{
        var enterprise=mock(EnterpriseAccessService.class);
        var sessions=mock(UserSessionRepository.class);
        var security=mock(UserSecurityRepository.class);
        session(sessions,7L,"sid7","family7");session(sessions,8L,"sid8","family8");
        when(enterprise.authenticate(any(EnterpriseJwtService.Claims.class))).thenAnswer(call->{
            var claim=call.<EnterpriseJwtService.Claims>getArgument(0);
            var user=new UserEntity();user.setId(claim.userId());user.setAccount("fixture");user.setName("Fixture");
            return new EnterpriseAccessService.AuthenticatedActor(new EnterpriseIdentityContext.Identity(
                    claim.userId(),claim.organizationId(),false,false,claim.sessionId(),true),user);
        });
        var beans=new StaticApplicationContext();
        beans.getBeanFactory().registerSingleton("communityAiIdentity",new CommunityAiIdentity(enterprise,sessions,security));
        beans.refresh();
        var registry=new StaticListableBeanFactory();
        var access=new AiAccess(registry.getBeanProvider(InteractiveAuthApi.class),new AiDeploymentMode(beans));
        var datasets=mock(CoreDatasetGroupRepository.class);
        var ds=new CoreDatasetGroup();ds.setId(19L);ds.setNodeType("dataset");ds.setName("Sales");
        when(datasets.findById(19L)).thenReturn(Optional.of(ds));
        var fields=mock(DatasetTableFieldManage.class);
        var metric=new DatasetTableFieldDTO();metric.setId(101L);metric.setDatasetGroupId(19L);metric.setName("Sales");
        metric.setOriginName("sales");metric.setDataeaseName("sales");metric.setDeType(3);metric.setGroupType("q");
        metric.setExtField(0);metric.setChecked(true);metric.setDesensitized(false);
        when(fields.listFieldsWithPermissions(19L)).thenReturn(List.of(metric));
        var revisions=mock(DataPolicyRevision.class);
        when(revisions.versions(List.of(19L))).thenReturn(new DataPolicyRevision.Versions(1,1,1,Map.of(19L,0L)));
        var guard=mock(VisualizationResourceGuard.class);
        var scene=new AiReportCreateScene(datasets,mock(DatasetGroupManage.class),fields,guard,
                mock(ResourceAuthorizationService.class),revisions,mock(ChartViewManege.class));
        registry.addBean("scene",scene);
        // Independent target scope, using the actual shared engine and synthetic model transport.
        var target=new AiConversationScene(){
            @Override public String code(){return "dataset-sql";}
            @Override public boolean editorConversation(){return true;}
            @Override public List<Resource> resources(){return List.of(new Resource("77","Fixture SQL"));}
            @Override public Context resolve(String id,String input){
                if(!"77".equals(id))throw io.dataease.ai.support.AiErrors.error("forbidden");
                return new Context("77","Fixture SQL","target-v1","Only discuss the target datasource.");
            }
            @Override public void authorize(Context context){
                if(!"77".equals(context.resourceId()))throw io.dataease.ai.support.AiErrors.error("forbidden");
            }
        };
        registry.addBean("target",target);
        var conversations=new AiConversationManage(registry.getBeanProvider(AiConversationScene.class),
                registry.getBeanProvider(AiRuntimeManage.class),access);
        registry.addBean("conversation",conversations);
        var modelServer=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        var requests=new CopyOnWriteArrayList<JsonNode>();var sent=new AtomicInteger();
        modelServer.createContext("/v1/chat/completions",exchange->{
            try{
                var input=JSON.readTree(exchange.getRequestBody().readAllBytes());requests.add(input);
                int number=sent.incrementAndGet();
                var messages=input.path("messages");String role=messages.get(messages.size()-1).path("role").asText();
                String output;
                if(!input.path("tools").isArray()||input.path("tools").isEmpty())
                    output=frame(Map.of("content","Review target reference only"),"stop");
                else if("tool".equals(role) && number == 4) {
                    var section = PLAN.replace("Sales","Average").replace("sum","avg");
                    output=frame(Map.of("tool_calls",List.of(Map.of("index",0,"id","fixture-call-"+number,"type","function",
                            "function",Map.of("name","append_dashboard_section","arguments",
                                    JSON.writeValueAsString(Map.of("plan",section)))))),"tool_calls");
                }
                else if("tool".equals(role))output=frame(Map.of("content","Validated report proposal"),"stop");
                else output=frame(Map.of("tool_calls",List.of(Map.of("index",0,"id","fixture-call-"+number,"type","function",
                        "function",Map.of("name","propose_dashboard","arguments",
                                JSON.writeValueAsString(Map.of("plan",number == 3 ? PLAN.replace("Sales","New sales") : PLAN)))))),"tool_calls");
                byte[] body=(output+"data: [DONE]\n\n").getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type","text/event-stream");exchange.sendResponseHeaders(200,body.length);
                exchange.getResponseBody().write(body);
            }catch(Exception error){exchange.close();throw new java.io.IOException(error);}
            finally{exchange.close();}
        });modelServer.start();
        var setting=new CoreAiSetting();setting.setEnabled(true);setting.setDefaultModelId(1L);setting.setRequestTimeoutSeconds(20);
        var model=new CoreAiModel();model.setId(1L);model.setName("Synthetic");model.setModelIdentifier("fixture");
        model.setBaseUrl("http://127.0.0.1:"+modelServer.getAddress().getPort()+"/v1");
        var key=new byte[32];new java.security.SecureRandom().nextBytes(key);
        var secrets=new AiSecrets("test:"+Base64.getEncoder().encodeToString(key),"test",JSON);
        model.setKeyEnvelope(secrets.encrypt("synthetic-fixture-only",1L));
        var config=mock(AiConfigurationManage.class);when(config.setting()).thenReturn(setting);when(config.available(1L)).thenReturn(model);
        var policies=mock(CoreAiOrgPolicyRepository.class);when(policies.findById(10L)).thenReturn(Optional.empty());
        var settingRepo=mock(CoreAiSettingRepository.class);when(settingRepo.admissionPolicy()).thenReturn(Optional.of(setting));
        when(settingRepo.findById(1L)).thenReturn(Optional.empty());
        var manager=new DataSourceTransactionManager(new DriverManagerDataSource("jdbc:h2:mem:ai_report_fixture_"+UUID.randomUUID(),"sa",""));
        var admission=new AiAdmission("ehcache","standalone",settingRepo,manager);
        var transport=new AiTransport(new AiOutboundPolicy(),admission,JSON);
        try{
            registry.addBean("runtime",new AiRuntimeManage(registry.getBeanProvider(AiFeature.class),config,policies,secrets,transport,JSON,access));
            var mvc=MockMvcBuilders.standaloneSetup(new AiConversationServer(conversations),
                            new io.dataease.ai.server.AiReportRecoveryServer(conversations),
                            new io.dataease.ai.server.AiConversationHandoffServer(conversations))
                    .setControllerAdvice(new io.dataease.exception.GlobalExceptionHandler()).build();
            actor(7L,"sid7");
            var opening=Map.of("scene","report-create","resourceId","19","editorId","fixture-editor","sql","","openKey","open-key");
            var session=postJson(mvc,"/ai/conversations",opening);
            String id=session.path("sessionId").asText(),context=session.path("contextVersion").asText();
            assertFalse(id.isBlank());assertEquals(id,postJson(mvc,"/ai/conversations",opening).path("sessionId").asText());
            String start="/ai/conversations/"+id+"/executions";
            String lookup = "/ai/report/execution/lookup";
            String taskKey = "report-" + "a".repeat(32);
            String retryKey = "b".repeat(32);
            var question=Map.of("contextVersion",context,"text","Create a sales KPI","submissionKey",taskKey);
            var execution=postJson(mvc,start,question);String run=execution.path("executionId").asText();
            assertEquals(run,postJson(mvc,start,question).path("executionId").asText());
            var blocked=poll(mvc,start+"/"+run+"/events?after=0");
            assertEquals("FAILED",blocked.path("status").asText());
            assertTrue(blocked.path("retryEligible").asBoolean());
            assertEquals("policy_blocked",blocked.path("events").get(0).path("error").asText());
            assertEquals(0,sent.get());
            // Restore the fixture's current admission row; retry the same immutable task.
            when(settingRepo.findById(1L)).thenReturn(Optional.of(setting));
            String retryPath=start+"/"+run+"/retry";
            var retry=Map.of("expectedAttemptId",blocked.path("attemptId").asText(),"retryKey",retryKey);
            var restarted=postJson(mvc,retryPath,retry);
            String retriedRun=restarted.path("executionId").asText();
            assertNotEquals(run,retriedRun);
            assertEquals(retriedRun,postJson(mvc,retryPath,retry).path("executionId").asText());
            var result=poll(mvc,start+"/"+retriedRun+"/events?after=0");
            assertEquals("COMPLETED",result.path("status").asText(),()->"Synthetic execution failed (sends="+sent.get()+"): "+result);
            assertEquals("REPORT_SUGGESTION",result.path("result").path("type").asText());
            var stages = new ArrayList<String>();
            for (var event : result.path("events")) {
                if (!"SKILL".equals(event.path("type").asText())) continue;
                var skill = event.path("tool");
                assertTrue(skill.path("parameters").isEmpty());
                assertTrue(skill.path("result").asText("").isEmpty());
                if ("SUCCEEDED".equals(skill.path("status").asText())) stages.add(skill.path("name").asText());
            }
            assertEquals(List.of("字段映射","图表规划","布局和主题","筛选和联动","原生方案校验"),stages);
            assertEquals("101",result.path("result").path("reportPlan").path("charts").get(0).path("metrics").get(0).path("fieldId").asText());
            assertEquals(2,sent.get());
            // Lookup cannot silently switch to a retry or launch another attempt.
            assertNotEquals(200,mvc.perform(post(lookup).contentType("application/json")
                    .content(JSON.writeValueAsBytes(Map.of("submissionKey", taskKey)))).andReturn().getResponse().getStatus());
            var retriedLookup = Map.of("submissionKey", taskKey, "retryKey", retryKey);
            var retrieved = postJson(mvc, lookup, retriedLookup);
            assertEquals(retriedRun, retrieved.at("/run/executionId").asText());
            assertEquals(id, retrieved.at("/run/context/sessionId").asText());
            assertEquals("19", retrieved.at("/datasetIds/0").asText());
            assertEquals(2, sent.get());
            String secondKey = "report-" + "c".repeat(32);
            String followUp = "Retain the KPI, rename it New sales and add an average";
            var second=postJson(mvc,start,Map.of("contextVersion",context,"text",followUp,"submissionKey",secondKey));
            var secondRun=second.path("executionId").asText();
            var combined = poll(mvc,start+"/"+secondRun+"/events?after=0");
            assertEquals("COMPLETED",combined.path("status").asText());
            assertEquals(2,combined.at("/result/reportPlan/charts").size());
            assertEquals("New sales",combined.at("/result/reportPlan/charts/0/title").asText());
            assertEquals("avg",combined.at("/result/reportPlan/charts/1/metrics/0/aggregation").asText());
            var latest = Map.of("submissionKey", secondKey);
            assertNotEquals(200,mvc.perform(post(lookup).contentType("application/json")
                    .content(JSON.writeValueAsBytes(retriedLookup))).andReturn().getResponse().getStatus());
            var restored = postJson(mvc, lookup, latest);
            assertEquals(secondRun, restored.at("/run/executionId").asText());
            assertEquals("Create a sales KPI", restored.at("/previous/0/question").asText());
            assertEquals(followUp, restored.path("question").asText());
            assertEquals(5,sent.get());
            // MockMvc releases its request after perform(). History normally calls these methods inside a request.
            var previous = RequestContextHolder.getRequestAttributes();
            var request = new ServletRequestAttributes(new MockHttpServletRequest());
            try {
                RequestContextHolder.setRequestAttributes(request);
                assertNull(conversations.reportArchive(id).checkpoint());
                var archived = conversations.reportArchive(id,true);
                assertNotNull(archived.checkpoint());
                var resumed = conversations.resumeReport(archived,"resume-editor");
                assertNotEquals(id,resumed.sessionId());
                assertEquals("19",resumed.resourceId());
                assertEquals(5,sent.get()); // No model call or query on restore.
                conversations.close(resumed.sessionId());
                var readOnly = conversations.restorePreview(archived);
                var application = new io.dataease.api.ai.conversation.AiConversationDtos.Application(
                        readOnly.session().contextVersion(), readOnly.session().draftVersion());
                assertNotNull(conversations.checkRestoredPreview(readOnly.session().sessionId(),
                        readOnly.previewId(), application).reportPlan());
                assertThrows(io.dataease.ai.support.AiErrors.Failure.class, () ->
                        conversations.checkApplication(readOnly.session().sessionId(), readOnly.previewId(), application));
                conversations.close(readOnly.session().sessionId());
            } finally {
                RequestContextHolder.setRequestAttributes(previous);
                request.requestCompleted();
            }
            var nextPrompt=requests.get(2).path("messages");
            assertTrue(nextPrompt.get(nextPrompt.size()-1).path("content").asText().contains("previousValidatedProposal"));
            var ticket=postJson(mvc,"/ai/conversation-handoff",Map.of("sessionId",id,"executionId",secondRun,"consent",true));
            String handoff=ticket.path("key").asText();
            assertFalse(handoff.isBlank());
            var targetOpen=Map.of("scene","dataset-sql","resourceId","77","editorId","target-editor","sql","","openKey","handoff-open","handoffKey",handoff);
            actor(8L,"sid8");
            assertEquals(403,mvc.perform(post(lookup).contentType("application/json")
                    .content(JSON.writeValueAsBytes(latest))).andReturn().getResponse().getStatus());
            assertEquals(403,mvc.perform(get(start+"/"+secondRun+"/events")).andReturn().getResponse().getStatus());
            assertNotEquals(200,mvc.perform(post("/ai/conversations").contentType("application/json").content(JSON.writeValueAsBytes(targetOpen)))
                    .andReturn().getResponse().getStatus());
            actor(7L,"sid7");
            var wrongScene=new HashMap<>(opening);wrongScene.put("openKey","wrong-scene");wrongScene.put("handoffKey",handoff);
            assertNotEquals(200,mvc.perform(post("/ai/conversations").contentType("application/json").content(JSON.writeValueAsBytes(wrongScene)))
                    .andReturn().getResponse().getStatus());
            var carried=postJson(mvc,"/ai/conversations",targetOpen);
            String targetId=carried.path("sessionId").asText();
            assertEquals(targetId,postJson(mvc,"/ai/conversations",targetOpen).path("sessionId").asText());
            var reused=new HashMap<>(targetOpen);reused.put("openKey","reuse-key");
            assertNotEquals(200,mvc.perform(post("/ai/conversations").contentType("application/json").content(JSON.writeValueAsBytes(reused)))
                    .andReturn().getResponse().getStatus());
            // Source editor may close. Only source authorization facts, not source tool history, travel.
            assertEquals(200,mvc.perform(delete("/ai/conversations/"+id)).andReturn().getResponse().getStatus());
            assertEquals(403,mvc.perform(post(lookup).contentType("application/json")
                    .content(JSON.writeValueAsBytes(latest))).andReturn().getResponse().getStatus());
            String targetStart="/ai/conversations/"+targetId+"/executions";
            var targetRun=postJson(mvc,targetStart,Map.of("contextVersion",carried.path("contextVersion").asText(),
                    "text","Use previous plan as a reference","submissionKey","handoff-task"));
            String targetExecution=targetRun.path("executionId").asText();
            var answer=poll(mvc,targetStart+"/"+targetExecution+"/events?after=0");
            assertEquals("COMPLETED",answer.path("status").asText(),()->"Target execution failed: "+answer.path("status"));
            assertEquals(6,sent.get());
            var targetMessages=requests.get(5).path("messages");
            var envelope=JSON.readTree(targetMessages.get(targetMessages.size()-1).path("content").asText());
            assertEquals("77",envelope.path("currentTarget").path("resourceId").asText());
            assertEquals("19",envelope.path("crossSceneReference").path("sourceResourceId").asText());
            assertEquals("101",envelope.path("crossSceneReference").path("reportPlan").path("charts").get(0).path("metrics").get(0).path("fieldId").asText());
            assertFalse(envelope.toString().contains("Validated report proposal"));
            assertFalse(requests.get(5).path("tools").toString().contains("propose_dashboard"));
            doThrow(io.dataease.ai.support.AiErrors.error("forbidden")).when(guard).dataset(19L,AuthEnum.USER);
            assertEquals(403,mvc.perform(get(targetStart+"/"+targetExecution+"/events")).andReturn().getResponse().getStatus());
            assertEquals(6,sent.get());
        }finally{
            conversations.destroy();transport.close();modelServer.stop(0);
            EnterpriseIdentityContext.clear();V3UserUtil.clear();beans.close();
        }
    }
}
