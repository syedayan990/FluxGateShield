package in.FluxGateShield.Gateway.Policy;

import in.FluxGateShield.Gateway.DTOs.GatewayRoute;
import in.FluxGateShield.Gateway.DTOs.RoutePolicies;
import in.FluxGateShield.Gateway.Exception.GatewayPolicyException;
import in.FluxGateShield.Gateway.Model.GatewayOutcome;
import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * NEW - policies.waf: a small "Web Application Firewall".
 * <p>
 * It looks at the path, the query string and (for text bodies) the first KBs of the body and blocks
 * requests that contain typical attack patterns. This is a BASIC protection layer, not a replacement for
 * a full WAF (e.g. OWASP Core Rule Set) - it catches the common automated attacks and scanners.
 * <pre>
 *   SQL_INJECTION     ' or '1'='1     union select     ; drop table
 *   XSS               &lt;script&gt;   javascript:   onerror=
 *   PATH_TRAVERSAL    ../   /etc/passwd     (path and query only)
 *   COMMAND_INJECTION ; cat /etc/...  | wget ...   $(curl ...)
 * </pre>
 */
@Slf4j
@Service
public class WafService {

    private record Rule(String name, Pattern pattern, boolean checkBody) {
    }

    private static final List<Rule> RULES = List.of(
            new Rule("SQL_INJECTION", Pattern.compile(
                    "(\\bunion\\b[\\s/*]+(all[\\s/*]+)?select\\b)"
                            + "|('\\s*or\\s*'?\\d*'?\\s*=\\s*'?\\d*)"
                            + "|(\\bor\\b\\s+\\d+\\s*=\\s*\\d+)"
                            + "|(;\\s*(drop|delete|truncate|alter|insert|update)\\s+)"
                            + "|(\\b(sleep|benchmark|pg_sleep)\\s*\\()"
                            + "|(\\binformation_schema\\b)|(\\bxp_cmdshell\\b)"
                            + "|('\\s*;?\\s*--)"), true),
            new Rule("XSS", Pattern.compile(
                    "(<\\s*script\\b)|(javascript\\s*:)|(\\bon(error|load|click|mouseover|focus)\\s*=)"
                            + "|(<\\s*iframe\\b)|(document\\.cookie)|(<\\s*img[^>]+src\\s*=\\s*['\"]?\\s*javascript)"), true),
            new Rule("PATH_TRAVERSAL", Pattern.compile(
                    "(\\.\\./)|(\\.\\.\\\\)|(/etc/passwd)|(/proc/self)|(c:\\\\windows)|(\\bboot\\.ini\\b)"), false),
            new Rule("COMMAND_INJECTION", Pattern.compile(
                    "([;|`]|&&|\\$\\()\\s*(cat|ls|id|whoami|wget|curl|nc|ncat|bash|sh|powershell|cmd)\\b"), true));

    private final int maxBodyScanBytes;

    public WafService(@Value("${gateway.waf.max-body-scan-bytes:65536}") int maxBodyScanBytes) {
        this.maxBodyScanBytes = maxBodyScanBytes;
    }

    public void inspect(GatewayRoute route, HttpServletRequest request, byte[] body) {
        RoutePolicies.Waf waf = route.policiesOrEmpty().getWaf();
        if (waf == null || !waf.isEnabled()) {
            return;
        }
        // decode twice: attackers hide "../" as %2e%2e%2f or even %252e%252e%252f
        String target = normalize(request.getRequestURI() + "?" + (request.getQueryString() == null ? "" : request.getQueryString()));
        String bodyText = isText(request.getContentType()) && body != null && body.length > 0
                ? normalize(new String(body, 0, Math.min(body.length, maxBodyScanBytes), StandardCharsets.UTF_8))
                : null;

        for (Rule rule : RULES) {
            if (rule.pattern().matcher(target).find()
                    || (rule.checkBody() && bodyText != null && rule.pattern().matcher(bodyText).find())) {
                log.warn("WAF blocked {} {} on route {} (rule {}) from {}", request.getMethod(),
                        request.getRequestURI(), route.getRouteId(), rule.name(), request.getRemoteAddr());
                throw new GatewayPolicyException(HttpStatus.FORBIDDEN, GatewayOutcome.WAF_BLOCKED,
                        "Request blocked by the web application firewall (" + rule.name() + ")");
            }
        }
    }

    static String normalize(String value) {
        String result = value;
        for (int i = 0; i < 2; i++) {
            try {
                result = URLDecoder.decode(result.replace("+", "%2B"), StandardCharsets.UTF_8);
            } catch (IllegalArgumentException exception) {
                break;   // broken %-encoding: scan what we have
            }
        }
        return result.toLowerCase(Locale.ROOT);
    }

    private static boolean isText(String contentType) {
        if (contentType == null) {
            return false;
        }
        String type = contentType.toLowerCase(Locale.ROOT);
        return type.startsWith("text/") || type.contains("json") || type.contains("xml")
                || type.startsWith("application/x-www-form-urlencoded");
    }
}
