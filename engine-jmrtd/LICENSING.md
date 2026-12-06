# Licensing of the JMRTD engine artifact

The code in this module is Apache-2.0, like the rest of the library. It
depends on components under the GNU Lesser General Public License:

| Component | Licence |
|---|---|
| `org.jmrtd:jmrtd` | LGPL-3.0-or-later |
| `net.sf.scuba:scuba-smartcards` | LGPL-3.0-or-later |
| `org.ejbca.cvc:cert-cvc` | LGPL-2.1 |
| `org.bouncycastle:*` | MIT (Bouncy Castle Licence) |

An application that ships this artifact distributes those components and has
to meet their terms (among others: say so, give the licence texts, and let a
user replace the LGPL components). That is why this engine is optional and
is not what the library uses by default. The core artifact has no LGPL
dependency; the build enforces it (`./gradlew checkDependencyLicenses`).
