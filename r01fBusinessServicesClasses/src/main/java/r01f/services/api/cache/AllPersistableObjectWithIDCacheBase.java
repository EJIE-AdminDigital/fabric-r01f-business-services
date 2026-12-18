package r01f.services.api.cache;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;

import jakarta.inject.Provider;
import r01f.model.PersistableModelObjectWithID;
import r01f.model.security.context.SecurityContext;
import r01f.oids.PersistableObjectID;
import r01f.oids.PersistableObjectOID;
import r01f.oids.refs.IsPersistableObjectWithIDRef;
import r01f.oids.refs.IsPersistableObjectWithIDRef.PersistableObjectWithIDRefFactory;
import r01f.services.interfaces.CRUDServicesForModelObjectWithID;
import r01f.services.interfaces.FindServicesForModelObject;

public abstract class AllPersistableObjectWithIDCacheBase<O extends PersistableObjectOID,I extends PersistableObjectID<O>,M extends PersistableModelObjectWithID<O,I>> 
			  extends AllPersistableObjectsCacheBase<O,M> {
/////////////////////////////////////////////////////////////////////////////////////////
//	FIELDS
/////////////////////////////////////////////////////////////////////////////////////////
	/**
	 * A bidirectional map to cache the OID-ID associations for the objects in the cache.
	 */
	protected final PersistableObjectRefSolverBase<O,I> _refSolver;
/////////////////////////////////////////////////////////////////////////////////////////
//	CONSTRUCTOR
/////////////////////////////////////////////////////////////////////////////////////////
	protected <CRUD extends CRUDServicesForModelObjectWithID<O,I,M>,
			   FIND extends FindServicesForModelObject<O,M>> AllPersistableObjectWithIDCacheBase(final Class<M> modelObjectType,
   																					   		  	 // the system security context provider needed for the cache
																					   		  	 final Provider<SecurityContext> securityContextProvider,
																					   		  	 // the CRUD & FIND services
																					   		  	 final CRUD crud,final FIND find) {
		this(modelObjectType,
			 Executors.newSingleThreadScheduledExecutor(),	// TODO is this a good idea? maybe the executor service should be injected instead of created here
			 securityContextProvider,
			 crud,find);
	}
	protected <CRUD extends CRUDServicesForModelObjectWithID<O,I,M>,
			   FIND extends FindServicesForModelObject<O,M>> AllPersistableObjectWithIDCacheBase(final Class<M> modelObjectType,
							   																  	 // the scheduled executor service for periodic tasks related to cache
							   																  	 final ScheduledExecutorService executorService,
							   																  	 // the system security context provider needed for the cache
							   																  	 final Provider<SecurityContext> securityContextProvider,
							   																  	 // the CRUD & FIND services
							   																  	 final CRUD crud,final FIND find) {
		this(modelObjectType, executorService, securityContextProvider, crud, find, DEFAULT_OBJECT_CACHE_MAXIMUM_SIZE);
	}
	
	/** Creates an ID-aware cache with an explicit bounded capacity. */
	protected <CRUD extends CRUDServicesForModelObjectWithID<O,I,M>,
			   FIND extends FindServicesForModelObject<O,M>> AllPersistableObjectWithIDCacheBase(final Class<M> modelObjectType,
																								 final Provider<SecurityContext> securityContextProvider,
																								 final CRUD crud,final FIND find,
																								 final long maximumSize) {
		this(modelObjectType, Executors.newSingleThreadScheduledExecutor(), securityContextProvider, crud, find, maximumSize);
	}
	
	/** Creates an ID-aware cache using the supplied scheduler and bounded capacity. */
	protected <CRUD extends CRUDServicesForModelObjectWithID<O,I,M>,
			   FIND extends FindServicesForModelObject<O,M>> AllPersistableObjectWithIDCacheBase(final Class<M> modelObjectType,
																								 final ScheduledExecutorService executorService,
																								 final Provider<SecurityContext> securityContextProvider,
																								 final CRUD crud,final FIND find,
																								 final long maximumSize) {
		super(modelObjectType,
			  executorService,
			  securityContextProvider,
			  crud,find,
			  maximumSize);
		_refSolver = new PersistableObjectRefSolverBase<>(// retrieve the ID of an object given its OID
														  oid -> _retrieveIddOf(oid),
														  // retrieve the OID of an object given its ID
														  id -> _retrieveOidOf(id)) {
						// nothing
					};
	}
/////////////////////////////////////////////////////////////////////////////////////////
//	
/////////////////////////////////////////////////////////////////////////////////////////
	private I _retrieveIddOf(final O oid) {
		return _crud().getIdOf(_securityContextProvider.get(),
							   oid)
					  .getOrDefault(null);
	}
	private O _retrieveOidOf(final I id) {
		return _crud().getOidOf(_securityContextProvider.get(),
								id)
					  .getOrDefault(null);
	}
	@SuppressWarnings("unchecked")
	private CRUDServicesForModelObjectWithID<O,I,M> _crud() {
		return (CRUDServicesForModelObjectWithID<O,I,M>)_crud;
	}
/////////////////////////////////////////////////////////////////////////////////////////
//	
/////////////////////////////////////////////////////////////////////////////////////////
	public I getIdOf(final O oid) {
		return _refSolver.getIdOf(oid);
	}
	public O getOidOf(final I id) {
		return _refSolver.getOidOf(id);
	}
/////////////////////////////////////////////////////////////////////////////////////////
//	
/////////////////////////////////////////////////////////////////////////////////////////	
	protected <R extends IsPersistableObjectWithIDRef<O,I>> R _completeRefIfNeeded(final R ref,
																				   final PersistableObjectWithIDRefFactory<O,I,R> refFactory) {
		return _refSolver.completeRefIfNeeded(ref,
											  refFactory);
	}
	protected <R extends IsPersistableObjectWithIDRef<O,I>> R _getRefOf(final O oid,
																	    final PersistableObjectWithIDRefFactory<O,I,R> refFactory) {
		return _refSolver.getRefOf(oid,
								   refFactory);
	}
	protected <R extends IsPersistableObjectWithIDRef<O,I>> R _getRefOf(final I id,
																	    final PersistableObjectWithIDRefFactory<O,I,R> refFactory) {
		return _refSolver.getRefOf(id,
								   refFactory);
	}
}
