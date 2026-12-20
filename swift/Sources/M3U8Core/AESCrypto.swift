// SPDX-License-Identifier: LicenseRef-MITNC-1.0
import CommonCrypto
import Foundation

public enum AES128 {
    public static let keySize = kCCKeySizeAES128
    public static let blockSize = kCCBlockSizeAES128

    /// AES-128-CBC decrypt with PKCS7 unpadding (RFC 8216 METHOD=AES-128).
    public static func decryptCBC(ciphertext: Data, key: Data, iv: Data) throws -> Data {
        try crypt(operation: CCOperation(kCCDecrypt), input: ciphertext, key: key, iv: iv)
    }

    /// AES-128-CBC encrypt with PKCS7 padding. Used by tests and round-trips.
    public static func encryptCBC(plaintext: Data, key: Data, iv: Data) throws -> Data {
        try crypt(operation: CCOperation(kCCEncrypt), input: plaintext, key: key, iv: iv)
    }

    /// Media Sequence Number as a 128-bit big-endian IV (RFC 8216 §5.2).
    public static func iv(forMediaSequence sequence: UInt64) -> Data {
        var iv = Data(repeating: 0, count: blockSize)
        var be = sequence.bigEndian
        withUnsafeBytes(of: &be) { buffer in
            iv.replaceSubrange(8..<16, with: buffer)
        }
        return iv
    }

    /// Parse an EXT-X-KEY IV attribute (`0x` hex, up to 128 bits). Short values are left-padded.
    public static func parseIV(_ raw: String) throws -> Data {
        var hex = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        if hex.lowercased().hasPrefix("0x") {
            hex = String(hex.dropFirst(2))
        }
        guard !hex.isEmpty, hex.count <= 32, hex.allSatisfy(\.isHexDigit) else {
            throw PlaylistError.invalidIV(raw)
        }
        if hex.count % 2 == 1 {
            hex = "0" + hex
        }
        var bytes = Data()
        bytes.reserveCapacity(hex.count / 2)
        var index = hex.startIndex
        while index < hex.endIndex {
            let next = hex.index(index, offsetBy: 2)
            guard let value = UInt8(hex[index..<next], radix: 16) else {
                throw PlaylistError.invalidIV(raw)
            }
            bytes.append(value)
            index = next
        }
        if bytes.count < blockSize {
            bytes = Data(repeating: 0, count: blockSize - bytes.count) + bytes
        }
        return bytes
    }

    private static func crypt(operation: CCOperation, input: Data, key: Data, iv: Data) throws -> Data {
        guard key.count == keySize else {
            throw CryptoError.invalidKeyLength(key.count)
        }
        guard iv.count == blockSize else {
            throw CryptoError.invalidIVLength(iv.count)
        }

        var output = Data(count: input.count + blockSize)
        let outputCapacity = output.count
        var outputLength = 0
        let status: CCCryptorStatus = output.withUnsafeMutableBytes { outputBytes in
            input.withUnsafeBytes { inputBytes in
                key.withUnsafeBytes { keyBytes in
                    iv.withUnsafeBytes { ivBytes in
                        CCCrypt(
                            operation,
                            CCAlgorithm(kCCAlgorithmAES),
                            CCOptions(kCCOptionPKCS7Padding),
                            keyBytes.baseAddress, key.count,
                            ivBytes.baseAddress,
                            inputBytes.baseAddress, input.count,
                            outputBytes.baseAddress, outputCapacity,
                            &outputLength
                        )
                    }
                }
            }
        }

        if operation == CCOperation(kCCDecrypt) {
            guard status == kCCSuccess else {
                throw CryptoError.decryptFailed(Int32(status))
            }
        } else {
            guard status == kCCSuccess else {
                throw CryptoError.encryptFailed(Int32(status))
            }
        }
        output.count = outputLength
        return output
    }
}
