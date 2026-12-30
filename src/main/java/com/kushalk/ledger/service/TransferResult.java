package com.kushalk.ledger.service;

/** The response plus whether it was replayed from a previous request with the same key. */
public record TransferResult(TransferResponse response, boolean replayed) {
}
