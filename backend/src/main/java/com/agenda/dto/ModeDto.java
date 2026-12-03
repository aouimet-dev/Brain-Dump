package com.agenda.dto;

import com.agenda.model.AppMode;
import jakarta.validation.constraints.NotNull;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ModeDto {
    @NotNull(message = "Le mode est obligatoire")
    private AppMode mode;
}
