package dev.certwatcher.domain;

import jakarta.validation.constraints.NotBlank;

public record AddDomainRequest(@NotBlank String hostname, Integer port) {
}
