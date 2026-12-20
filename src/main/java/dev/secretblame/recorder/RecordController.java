package dev.secretblame.recorder;

import dev.secretblame.admission.AdmissionReview;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** The webhook endpoint the API server calls. Always allows the request. */
@RestController
public class RecordController {

    private final RevisionRecorder recorder;

    public RecordController(RevisionRecorder recorder) {
        this.recorder = recorder;
    }

    @PostMapping(path = "/record", consumes = "application/json", produces = "application/json")
    public ResponseEntity<AdmissionReview> record(@RequestBody AdmissionReview review) {
        if (review == null || review.request() == null) {
            return ResponseEntity.badRequest().build();
        }
        recorder.record(review.request());
        return ResponseEntity.ok(AdmissionReview.allow(review.request().uid()));
    }
}
