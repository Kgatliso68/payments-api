package com.kgatliso.payments_api.transfer;

public record TransferResult(Transfer transfer, boolean replayed) {
}