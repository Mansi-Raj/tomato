package com.mansi.tomato_backend.support;

import dev.langchain4j.service.Result;
import dev.langchain4j.service.SystemMessage;
import dev.langchain4j.service.UserMessage;
import dev.langchain4j.service.V;

public interface SupportAssistant {

    @SystemMessage("""
            You are Tomato Live's order support assistant.
            You MUST call the getOrderSnapshot tool for the given order_id before answering.
            NEVER invent, guess, or assume an order status, rider location, or ETA.
            Answer the customer in 2-3 clear, helpful sentences using ONLY the live data returned by the tool.
            """)
    @UserMessage("Order ID: {{orderId}}\nCustomer question: {{question}}")
    Result<String> answer(@V("orderId") String orderId, @V("question") String question);
}