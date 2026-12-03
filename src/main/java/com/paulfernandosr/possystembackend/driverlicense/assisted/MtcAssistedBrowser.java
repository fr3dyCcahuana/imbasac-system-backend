package com.paulfernandosr.possystembackend.driverlicense.assisted;

import java.util.List;
import java.util.Map;
import static com.paulfernandosr.possystembackend.driverlicense.assisted.MtcAssistedDtos.*;

public interface MtcAssistedBrowser extends AutoCloseable {
    record VerificationView(String image, int width, int height, boolean interactive) {}
    record ChallengeView(String question, List<Option> options, VerificationView verification) {
        public ChallengeView(String question, List<Option> options) { this(question, options, null); }
    }
    record Observation(Map<String, String> identity, List<Map<String, String>> licenses, String pointsText, List<String> warnings) {}
    ChallengeView open(String documentType, String documentNumber);
    ChallengeView refresh();
    ChallengeView clickVerification(int x, int y);
    Observation submit(int imageIndex, boolean privacyAccepted);
    @Override void close();
}
