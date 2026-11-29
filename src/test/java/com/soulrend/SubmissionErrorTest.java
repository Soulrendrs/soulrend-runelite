package com.soulrend;

import org.junit.Test;
import static org.junit.Assert.*;

public class SubmissionErrorTest {
    @Test
    public void conflictIsPermanent() {
        assertTrue(BingoApiClient.submissionError("Submission failed", 409,
            "{\"error\":\"Tile already complete\"}") instanceof BingoApiClient.PermanentSubmissionException);
    }

    @Test
    public void chatGetsTheSitesSentenceNotTheRawResponse() {
        java.io.IOException refused = BingoApiClient.submissionError(
            "Submission failed", 403, "{\"error\":\"Sign-ups are closed\",\"code\":\"closed\"}");
        assertEquals("Sign-ups are closed", BingoApiClient.forPlayer(refused));
        assertTrue(refused.getMessage().contains("HTTP 403"));
        java.io.IOException noWords = BingoApiClient.submissionError("Submission failed", 503, "<html>oops</html>");
        assertEquals("the clan's site is having trouble", BingoApiClient.forPlayer(noWords));
        assertEquals("couldn't reach the site", BingoApiClient.forPlayer(new java.io.IOException("timeout")));
    }
}
