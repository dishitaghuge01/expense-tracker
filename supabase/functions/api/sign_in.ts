import { errors, type JWTVerifyGetKey, jwtVerify } from "npm:jose@6.3.1";

/** The user's ID, or null when the token is not a valid, current sign-in. */
export type SignIn = (token: string) => Promise<string | null>;

const uuid = /^[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}$/;

/** [keys] are Supabase Auth's public keys. The project must use an ES256 signing key, not the old shared secret. */
export function signInChecker(keys: JWTVerifyGetKey, issuer: string): SignIn {
  return async (token) => {
    try {
      const { payload } = await jwtVerify(token, keys, {
        algorithms: ["ES256"],
        issuer,
        audience: "authenticated",
        requiredClaims: ["sub", "exp"],
        clockTolerance: 5,
      });
      const person = payload.role === "authenticated" && payload.is_anonymous !== true;
      return person && uuid.test(payload.sub!) ? payload.sub! : null;
    } catch (failure) {
      // Not being able to fetch the keys is our problem, not a bad sign-in: signing the user out would not help.
      if (failure instanceof errors.JWKSTimeout || !(failure instanceof errors.JOSEError)) throw failure;
      if (failure.code === "ERR_JOSE_GENERIC" || failure.code === "ERR_JWKS_INVALID") throw failure;
      return null;
    }
  };
}
