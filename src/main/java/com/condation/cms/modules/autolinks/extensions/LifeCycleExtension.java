package com.condation.cms.modules.autolinks.extensions;

/*-
 * #%L
 * autolinks-module
 * %%
 * Copyright (C) 2024 - 2025 CondationCMS
 * %%
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as
 * published by the Free Software Foundation, either version 3 of the
 * License, or (at your option) any later version.
 * 
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 * 
 * You should have received a copy of the GNU General Public
 * License along with this program.  If not, see
 * <http://www.gnu.org/licenses/gpl-3.0.html>.
 * #L%
 */

import com.condation.cms.api.eventbus.events.ContentChangedEvent;
import com.condation.cms.api.eventbus.events.InvalidateContentCacheEvent;
import com.condation.cms.api.eventbus.events.lifecycle.HostReadyEvent;
import com.condation.cms.api.eventbus.events.ReIndexContentMetaDataEvent;
import com.condation.cms.api.eventbus.events.ReloadTaxonomyConfig;
import com.condation.cms.api.feature.features.CronJobSchedulerFeature;
import com.condation.cms.api.feature.features.DBFeature;
import com.condation.cms.api.feature.features.EventBusFeature;
import com.condation.cms.api.feature.features.RepositoryFeature;
import com.condation.cms.api.module.SiteModuleContext;
import com.condation.cms.modules.autolinks.linking.KeywordConfiguration;
import com.condation.cms.modules.autolinks.linking.KeywordLinkProcessor;
import com.condation.modules.api.annotation.Extension;
import com.condation.modules.api.ModuleLifeCycleExtension;
import java.util.concurrent.atomic.AtomicBoolean;
import lombok.extern.slf4j.Slf4j;

@Slf4j
@Extension(ModuleLifeCycleExtension.class)
public class LifeCycleExtension extends ModuleLifeCycleExtension<SiteModuleContext> {
	private final AtomicBoolean dirty = new AtomicBoolean(true);
	private int ticks;
	private static final String JOB = "autolinks-module.refresh";

	@Override
	public void init() {
		var events = getContext().get(EventBusFeature.class).eventBus();
		// EventBus has no unregister method. Capture only the flag, not the site context.
		var pending = dirty;
		events.register(ContentChangedEvent.class, event -> pending.set(true));
		events.register(ReloadTaxonomyConfig.class, event -> pending.set(true));
		events.register(ReIndexContentMetaDataEvent.class, event -> pending.set(true));
		events.register(HostReadyEvent.class, event -> pending.set(true));
	}

	@Override
	public void activate() {
		var db = getContext().get(DBFeature.class).db();
		var config = new KeywordConfiguration(db.getFileSystem().resolve("config/autolinks.yaml"),
				getContext().get(RepositoryFeature.class).contentRepository(), db);
		var processor = new KeywordLinkProcessor();
		getContext().add(KeywordLinkProcessor.class, processor);
		dirty.set(true);
		refresh(processor, config, true);
		getContext().get(CronJobSchedulerFeature.class).cronJobScheduler()
				.schedule("0/15 * * * * ? *", JOB, job -> refresh(processor, config, false));
	}

	private synchronized void refresh(KeywordLinkProcessor processor, KeywordConfiguration config, boolean initial) {
		try {
			// Batch file events and rescan every five minutes in case an event was missed.
			boolean reload = dirty.getAndSet(false) || ++ticks >= 20;
			if (reload) {
				ticks = 0;
			}
			if (processor.refresh(config, reload) && !initial) {
				getContext().get(EventBusFeature.class).eventBus().publish(new InvalidateContentCacheEvent());
			}
		} catch (Exception ex) {
			dirty.set(true);
			log.error("Unable to refresh autolinks, keeping the previous keyword index", ex);
		}
	}

	@Override
	public void deactivate() {
		getContext().get(CronJobSchedulerFeature.class).cronJobScheduler().remove(JOB);
	}
}
