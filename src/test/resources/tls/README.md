Throwaway test certificates (valid for 100 years, private keys are not secrets).

- `localhost.p12`: self-signed, valid for `localhost` / `127.0.0.1`; `localhost.pem` is its public part.
- `wrong-host.p12`: self-signed for `other.invalid`, so it never matches the host the tests connect to.

Regenerate with `keytool -genkeypair -alias localhost -keyalg RSA -keysize 2048 -validity 36500
-storetype PKCS12 -keystore localhost.p12 -storepass changeit -dname CN=localhost
-ext SAN=dns:localhost,ip:127.0.0.1` (and likewise for the other).
