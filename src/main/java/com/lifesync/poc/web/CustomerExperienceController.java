package com.lifesync.poc.web;

import com.lifesync.poc.conversation.*;
import com.lifesync.poc.product.*;
import com.lifesync.poc.consent.PlccContactService;
import jakarta.servlet.http.HttpSession;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;

@Controller
public class CustomerExperienceController {
    static final String SNAPSHOT="customerGraphSnapshot";
    static final String CONVERSATION="customerConversation";
    static final String TOKEN="conversationToken";
    record Snapshot(CustomerSubgraph graph,long loadedAt) {}
    public record Question(String customerId,String question,String conversationId,String token,String action) {}
    private final ConversationService conversations;
    private final PlccContactService contacts;
    public CustomerExperienceController(ConversationService conversations,PlccContactService contacts){this.conversations=conversations;this.contacts=contacts;}
    @GetMapping({"/","/login","/experience","/customer-agent"})
    public String page(@RequestParam(required=false) String customerId,@RequestParam(defaultValue="") String question,@RequestParam(defaultValue="false") boolean fresh,
                       Model model,HttpSession session,HttpServletRequest http){
        boolean customerAgent = customerAgent(http);
        model.addAttribute("customerAgent",customerAgent);
        boolean signedIn = http.getUserPrincipal() != null;
        model.addAttribute("signedIn", signedIn);
        if (customerAgent && (customerId == null || customerId.isBlank()) && signedIn)
            customerId = http.getUserPrincipal().getName();
        model.addAttribute("customerIdInput",customerAgent && customerId != null ? customerId : "");
        model.addAttribute("questionInput","");
        if(customerId!=null&&!customerId.isBlank()) {
            try {
                ConversationState state=(ConversationState)session.getAttribute(sessionKey(CONVERSATION,customerAgent));
                if(fresh||state==null||!state.profile().customerId().equals(customerId.strip())){
                    state=conversations.start(customerId.strip());
                    session.setAttribute(sessionKey(CONVERSATION,customerAgent),state);session.setAttribute(sessionKey(TOKEN,customerAgent),UUID.randomUUID().toString());
                    session.removeAttribute(sessionKey(SNAPSHOT,customerAgent));session.removeAttribute(sessionKey("plccContactToken",customerAgent));
                } else conversations.refreshProfile(state);
                model.addAttribute("conversation",state);model.addAttribute("profile",state.profile());
                model.addAttribute("messages",state.messages());model.addAttribute("chatToken",session.getAttribute(sessionKey(TOKEN,customerAgent)));
                consent(state.lastReply(),model,session,customerAgent);
            } catch(IllegalArgumentException|NoSuchElementException ex){model.addAttribute("error",ex.getMessage());}
            catch(Exception ex){model.addAttribute("error","Customer details are temporarily unavailable. Please retry.");}
        }
        return customerAgent ? "customer-agent" : "experience";
    }
    @PostMapping(value={"/experience/chat","/experience/question","/customer-agent/chat"},consumes="application/json")
    public String chat(@RequestBody Question request,Model model,HttpSession session,HttpServletRequest http){
        boolean customerAgent = customerAgent(http);
        model.addAttribute("customerAgent",customerAgent);
        ConversationState state=validated(request,session,customerAgent);
        ConversationState.Reply reply;
        try{reply=request.action()==null?conversations.turn(state,request.question()):conversations.turn(state,request.question(),request.action());}
        catch(IllegalArgumentException ex){throw new ResponseStatusException(HttpStatus.BAD_REQUEST,ex.getMessage());}
        catch(IllegalStateException ex){throw new ResponseStatusException(HttpStatus.CONFLICT,ex.getMessage());}
        if(session.getAttribute(sessionKey(CONVERSATION,customerAgent))!=state)throw new ResponseStatusException(HttpStatus.CONFLICT,"Customer selection changed. Reload this page.");
        model.addAttribute("reply",reply);model.addAttribute("messages",state.messages());consent(reply,model,session,customerAgent);
        return "fragments/conversation :: turn";
    }
    @PostMapping(value={"/experience/reset","/customer-agent/reset"},consumes="application/json")
    @ResponseBody public Map<String,String> reset(@RequestBody Question request,HttpSession session,HttpServletRequest http){
        boolean customerAgent = customerAgent(http);
        var state=validated(request,session,customerAgent);
        if(!state.resetIfIdle())throw new ResponseStatusException(HttpStatus.CONFLICT,"Wait for the current reply before starting a new chat.");
        session.removeAttribute(sessionKey(SNAPSHOT,customerAgent));session.removeAttribute(sessionKey("plccContactToken",customerAgent));
        return Map.of("status","cleared");
    }
    static boolean customerAgent(HttpServletRequest request) {
        return request.getRequestURI().substring(request.getContextPath().length()).startsWith("/customer-agent");
    }

    static String sessionKey(String name, boolean customerAgent) {
        return customerAgent ? name + ".customerAgent" : name;
    }

    private ConversationState validated(Question q,HttpSession session,boolean customerAgent){
        Object value=session.getAttribute(sessionKey(CONVERSATION,customerAgent));String expected=(String)session.getAttribute(sessionKey(TOKEN,customerAgent));
        if(!(value instanceof ConversationState state)||q.customerId()==null||!q.customerId().equals(state.profile().customerId())
            ||q.conversationId()==null||!q.conversationId().equals(state.id())||q.token()==null||expected==null||q.token().length()>100
            ||!MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8),q.token().getBytes(StandardCharsets.UTF_8)))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,"Reload the selected customer before sending a message.");
        return state;
    }
    private void consent(ConversationState.Reply reply,Model model,HttpSession session,boolean customerAgent){
        if(reply==null||!reply.showConsent()||reply.graph()==null)return;
        session.setAttribute(sessionKey(SNAPSHOT,customerAgent),new Snapshot(reply.graph(),System.currentTimeMillis()));
        boolean saved=contacts.hasConsent(reply.graph().customerId());model.addAttribute("contactSaved",saved);
        if(saved)session.removeAttribute(sessionKey("plccContactToken",customerAgent));
        else {String token=UUID.randomUUID().toString();session.setAttribute(sessionKey("plccContactToken",customerAgent),token);
            model.addAttribute("contactToken",token);model.addAttribute("contactCustomerId",reply.graph().customerId());
            model.addAttribute("consentText",PlccContactService.CONSENT_TEXT);}
    }
}
