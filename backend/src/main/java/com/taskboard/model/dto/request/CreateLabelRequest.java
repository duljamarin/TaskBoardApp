package com.taskboard.model.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Builder;

/**
 * Request object for creating or updating a label.
 */
@Builder
public record CreateLabelRequest(

        @NotBlank(message = "Label name is required")
        @Size(min = 1, max = 50, message = "Label name must be between 1 and 50 characters")
        String name,

        String color
) {

    /**
     * Applied by {@code LabelService.createLabel} when the client omits a colour.
     *
     * <p>Deliberately <em>not</em> defaulted in a compact constructor, unlike
     * {@link CreateBoardRequest}: this record serves update as well as create, and update needs to
     * tell "no colour supplied" from "set the colour to this". Normalising null here made
     * {@code updateLabel}'s {@code request.color() != null} guard always true, so renaming a label
     * silently repainted it with the default.
     */
    public static final String DEFAULT_COLOR = "#3498db";
}
