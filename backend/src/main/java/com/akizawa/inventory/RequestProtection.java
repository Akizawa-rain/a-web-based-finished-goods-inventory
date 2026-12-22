package com.akizawa.inventory;

import java.io.IOException;
import jakarta.servlet.*;
import jakarta.servlet.http.*;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

@Component
public class RequestProtection extends OncePerRequestFilter {
    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
            FilterChain chain) throws ServletException, IOException {
        if (request.getMethod().equals("POST")) {
            String contentType=request.getContentType();
            if (contentType==null || !contentType.startsWith("application/json")) {
                response.sendError(415,"JSON is required");
                return;
            }
            if ("cross-site".equals(request.getHeader("Sec-Fetch-Site"))) {
                response.sendError(403,"Cross-site mutation rejected");
                return;
            }
        }
        chain.doFilter(request,response);
    }
}
