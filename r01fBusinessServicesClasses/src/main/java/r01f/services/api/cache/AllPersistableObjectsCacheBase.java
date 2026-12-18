package r01f.services.api.cache;

import java.time.Instant;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;

import jakarta.inject.Provider;
import lombok.extern.slf4j.Slf4j;
import r01f.model.PersistableModelObject;
import r01f.model.security.context.SecurityContext;
import r01f.oids.PersistableObjectOID;
import r01f.patterns.ThrowingFunction;
import r01f.services.interfaces.CRUDServicesForModelObject;
import r01f.services.interfaces.FindServicesForModelObject;
import r01f.types.TimeLapse;
import r01f.util.types.collections.CollectionUtils;

/**
 * A cache for objects
 * It contains TWO levels of cache:
 * 		[1] - A cache for the list of objects oids (e.g. the list of admins oids)
 * 		[2] - A cache for the objects (see {@link PersistableObjectCacheBase})
 * 
 * The caches are refreshed periodically:
 * 		[1] - The list of objects oids is refreshed periodically (e.g. every 5 minutes)
 * 		[2] - The objects:
 * 					- EXPIRES time after being cached (so they disappear from the cache and are retrieved again when needed)
 * 					- Are REFRESHED time after being cached (so they are reloaded in the cache if they have been updated in the DB since they were cached)
 * 
 * usage: just extend
 * <pre class='brush:java'>
 *		@Slf4j
 *		public class SampleObjCache
 *		     extends AllPersistableObjectCacheBase<SampleObjOID,SampleObj> {
 *
 *			public SampleObjCache(// the system security context provider needed for the cache
 *								  final Provider<SecurityContext> securityContextProvider,
 *								  final DN00CRUDServicesForClientApp clientAppCRUD,final DN00FindServicesForClientApp clientAppFind) {
 *				super(SampleObj.class,
 *					  securityContextProvider,
 *					  clientAppCRUD,clientAppFind);
 *			}
 *			public Collection<SampleObjOID> getClientAppOids() {
 *				return _getPersistableObjectsOids();
 *			}
 *			public Collection<SampleObj> getAllClientApps() {
 *				return _getAllPersistableObjects();
 *			}
 *			public SampleObj getClientApp(final SampleObjOID clientApp) {
 *				return _getPersistableObject(clientApp);
 *			}
 *		}
 * </pre>
 */
@Slf4j
public abstract class AllPersistableObjectsCacheBase<O extends PersistableObjectOID,M extends PersistableModelObject<O>>
    	      extends PersistableObjectCacheBase<O,M> {
/////////////////////////////////////////////////////////////////////////////////////////
//	CONSTANTS
/////////////////////////////////////////////////////////////////////////////////////////	
	public static final TimeLapse OIDs_CACHE_REFRESH_INTERVAL = TimeLapse.createFor("5min");
/////////////////////////////////////////////////////////////////////////////////////////
//	FIELDS
/////////////////////////////////////////////////////////////////////////////////////////	
	/**
	 * A cached list of all the objects registered in the system. 
	 */
	protected final AtomicReference<Collection<O>> _oidsCache = new AtomicReference<>(List.of());	// thread-safe cache 
																									// AtomicReference is a good solution when the collection is threaten as a whole, 
																									// e.g. when refreshing the whole list of oids at once and not item by item)
																									// if the cache is updated item by item, use a concurrent collection (e.g. ConcurrentHashMap) instead
	protected Instant _oidsCacheLastRefreshAt;
	protected final FindServicesForModelObject<O,M> _find;
/////////////////////////////////////////////////////////////////////////////////////////
//	CONSTRUCTOR
/////////////////////////////////////////////////////////////////////////////////////////
	protected <CRUD extends CRUDServicesForModelObject<O,M>,
			   FIND extends FindServicesForModelObject<O,M>> AllPersistableObjectsCacheBase(final Class<M> modelObjectType,
					   																    	// the system security context provider needed for the cache
																							final Provider<SecurityContext> securityContextProvider,
																							// the CRUD & FIND services
																							final CRUD crud,final FIND find) {
		this(modelObjectType,
			 Executors.newSingleThreadScheduledExecutor(),	// TODO is this a good idea? maybe the executor service should be injected instead of created here
			 securityContextProvider,
			 crud,find);
	}
	protected <CRUD extends CRUDServicesForModelObject<O,M>,
			   FIND extends FindServicesForModelObject<O,M>> AllPersistableObjectsCacheBase(final Class<M> modelObjectType,
					   																		// the scheduled executor service for periodic tasks related to cache
					   																		final ScheduledExecutorService executorService,
					   																		// the system security context provider needed for the cache
					   																		final Provider<SecurityContext> securityContextProvider,
					   																		// the CRUD & FIND services
					   																		final CRUD crud,final FIND find) {
		this(modelObjectType, executorService, securityContextProvider, crud, find, DEFAULT_OBJECT_CACHE_MAXIMUM_SIZE);
	}
	// Generated by GitHub Copilot - Dec-16-2026 and reviewed and validated by a human
	/** Creates the object and OID caches with a bounded object-cache capacity. */
	protected <CRUD extends CRUDServicesForModelObject<O,M>,
			   FIND extends FindServicesForModelObject<O,M>> AllPersistableObjectsCacheBase(final Class<M> modelObjectType,
																							final ScheduledExecutorService executorService,
																							final Provider<SecurityContext> securityContextProvider,
																							final CRUD crud,final FIND find,
																							final long maximumSize) {
		super(modelObjectType,
			  executorService,
			  securityContextProvider,
			  crud,
			  maximumSize);
		_find = find;
	}
/////////////////////////////////////////////////////////////////////////////////////////
//	ACCESSORS
/////////////////////////////////////////////////////////////////////////////////////////	
	/**
	 * Loads all the objects in the system (using the cached list of oids)
	 * BEWARE!!! This is a SYNC call that loads ALL the objects!!!!
	 * @return
	 */
	protected Collection<O> _getPersistableObjectsOids() {
		Collection<O> objsOids = _oidsCache.get();
		// force refresh if the cache is empty (e.g. at startup)
		if (CollectionUtils.isNullOrEmpty(objsOids)) this.refreshOidsCache();	// BEWARE!! this is a SYNC call (it should ONLY be used at startup to load the initial cache)
		
		return _oidsCache.get();
	}
	/**
	 * Loads all the objects in the system (using the cached list of oids)
	 * BEWARE!!! This is a SYNC call that loads ALL the objects!!!!
	 * @return
	 */
	protected Collection<M> _getAllPersistableObjects() {
		return _getPersistableObjectsOids()					// cached list of objs oids
				   .stream()
				   .map(ThrowingFunction.exceptionIgnoredAndReturnNull(this::_getPersistableObject))		// cached for each oid
				   .filter(Objects::nonNull)	// filter out nulls (in case of error loading the obj for an oid)
				   .collect(Collectors.toList());
	}
	public boolean exists(final O objOid) {
		if (_oidsCacheLastRefreshAt == null) this.refreshOidsCache();
		return _oidsCache.get()
						 .contains(objOid);
	}
/////////////////////////////////////////////////////////////////////////////////////////
//	ServiceHandler
/////////////////////////////////////////////////////////////////////////////////////////
	@Override
	public void start() {
		super.start();
		_scheduler.scheduleAtFixedRate(this::refreshOidsCache, 
									   15000,	// initial delay
									   OIDs_CACHE_REFRESH_INTERVAL.asMillis(),TimeUnit.MILLISECONDS);
	}
/////////////////////////////////////////////////////////////////////////////////////////
//	ADMIN LIST CACHE
/////////////////////////////////////////////////////////////////////////////////////////	
	public void refreshOidsCache() {
		log.warn("[{} cache]: refresh the objs list",
				 _modelObjectType.getSimpleName());
		
        // [1] - Load the objs oids
        Collection<O> oids = _find.findAll(_securityContextProvider.get())
								  .getOrThrow();
        // [2] - Wrap in unmodifiable list for safety and swap it in
        _oidsCache.set(Collections.unmodifiableCollection(oids));
	}
}
