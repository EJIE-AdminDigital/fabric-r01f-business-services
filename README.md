# r01fBusinessServices

The persistable-object cache constructors retain a default maximum of 100
entries. Subclasses can supply an explicit positive `maximumSize` through the
capacity-aware constructors, including `AllPersistableObjectWithIDCacheBase`.
Expiration and refresh remain five minutes; increasing capacity does not
disable either policy.

`SummarizerServiceBase` also accepts an explicit positive capacity while its
original constructor keeps the 100-entry default.
