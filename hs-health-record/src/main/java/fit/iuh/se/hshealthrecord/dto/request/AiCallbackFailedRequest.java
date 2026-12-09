package fit.iuh.se.hshealthrecord.dto.request;

import fit.iuh.se.hshealthrecord.entity.enums.RecordFailureCode;
import jakarta.validation.constraints.NotNull;
import lombok.*;
import lombok.experimental.FieldDefaults;

@NoArgsConstructor
@AllArgsConstructor
@Getter
@Setter
@FieldDefaults(level = AccessLevel.PRIVATE)
public class AiCallbackFailedRequest {

    @NotNull(message = "{validation.record-id-required}")
    Long recordId;

    String errorReason;

    RecordFailureCode failureCode;
}
