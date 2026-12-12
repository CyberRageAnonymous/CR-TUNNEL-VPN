# NapsternetV Gen-2 test fixture

`gen2_v2ray_test.npvs` is a synthetic Gen-2 (v5) export for testing the new
`.npvs` import path. It contains one VLESS profile and is not connected to a
real server.

## Expected import result

- One config named `NPVS Gen-2 import test`
- Protocol: VLESS
- Address: `gen2-test.example.com`
- Port: `443`
- UUID: `11111111-2222-4333-8444-555555555555`
- Transport: TCP
- Security: TLS with SNI `gen2-test.example.com` and fingerprint `chrome`

The config will not pass a connection test because the host does not exist.
Importing it and showing the profile is the expected result.

## Verification

The file was decoded with the reference decrypter before being added here, and
its creator signature is valid. SHA-256:

```
909a8c7f523af6dc7581a983210c3ff2c04c8192e3c3a0d505a6a6faf7e89130
```
