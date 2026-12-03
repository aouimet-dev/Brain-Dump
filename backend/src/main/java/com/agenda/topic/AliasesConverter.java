package com.agenda.topic;

import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;

import java.util.Arrays;
import java.util.List;

/** Stocke les alias d'un projet sur une seule colonne, un par ligne. */
@Converter
class AliasesConverter implements AttributeConverter<List<String>, String> {

    @Override
    public String convertToDatabaseColumn(List<String> aliases) {
        return aliases == null || aliases.isEmpty() ? null : String.join("\n", aliases);
    }

    @Override
    public List<String> convertToEntityAttribute(String column) {
        return column == null || column.isBlank()
                ? List.of()
                : Arrays.stream(column.split("\n")).filter(s -> !s.isBlank()).toList();
    }
}
