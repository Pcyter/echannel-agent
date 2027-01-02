package com.nxch.agent.app.dto;

import com.nxch.agent.core.attachment.AttachmentRef;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/** 附件与文本合并发送的入参校验：仅附件无文本可发送，既无文本也无附件仍拒绝。 */
class ChatRequestValidationTest {

    private final Validator validator = Validation.buildDefaultValidatorFactory().getValidator();

    @Test
    void blankInputWithoutAttachmentsIsRejected() {
        Set<ConstraintViolation<ChatRequest>> violations =
                validator.validate(new ChatRequest("s1", " ", List.of(), 8));

        assertThat(violations).anySatisfy(v -> assertThat(v.getMessage()).contains("input 不能为空"));
    }

    @Test
    void blankInputWithAttachmentIsAccepted() {
        ChatRequest request = new ChatRequest("s1", "", List.of(), 8,
                List.of(new AttachmentRef("att-1", "shot.png", "image/png")));

        assertThat(validator.validate(request)).isEmpty();
    }
}
