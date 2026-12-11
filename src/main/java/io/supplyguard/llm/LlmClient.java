package io.supplyguard.llm;

import io.supplyguard.core.ServiceException;

/** A replaceable language model (NFR-8). Implementations must be safe for use by many threads. */
public interface LlmClient {
    /**
     * Asks whether the project uses the vulnerable code.
     *
     * @param request the finding and relevant code
     * @return the model's opinion; UNKNOWN when it cannot tell
     * @throws ServiceException if no usable answer arrives, including timeouts and spent budget
     * @requires request is not null
     * @ensures nothing outside the model service is changed
     */
    Assessment assess(AssessmentRequest request);
}
